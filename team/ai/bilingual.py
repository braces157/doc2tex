"""Train and evaluate low-rank attention and feed-forward updates on cached states."""
import argparse
import hashlib
import json
from pathlib import Path

import torch
from torch import nn
from torch.nn import functional as F
from safetensors.torch import load_file, save_file

from corpus import records
from examples import system_instruction
from train import REVISION

RANK = 8
PROJECTIONS = {
    "attn_output": "self_attn.o_proj",
    "ffn_gate": "mlp.gate_proj",
    "ffn_up": "mlp.up_proj",
    "ffn_down": "mlp.down_proj",
}


class Update(nn.Module):
    def __init__(self, weight):
        super().__init__()
        self.register_buffer("weight", weight)
        self.A = nn.Parameter(torch.randn(RANK, weight.size(1)) / weight.size(1)**0.5)
        self.B = nn.Parameter(torch.zeros(weight.size(0), RANK))

    def forward(self, x):
        return F.linear(x, self.weight) + F.linear(F.linear(x.float(), self.A), self.B).to(x.dtype)


class Readout(nn.Module):
    def __init__(self, state, dtype):
        super().__init__()
        prefix = "model.language_model."
        layer = prefix+"layers.23."
        self.register_buffer("pre", state[layer+"post_attention_layernorm.weight"].float()+1)
        self.register_buffer("post", state[prefix+"norm.weight"].float()+1)
        for name, path in PROJECTIONS.items():
            self.add_module(name, Update(state[layer+path+".weight"].to(dtype)))

    @staticmethod
    def norm(x, scale):
        z = x.float()
        return (z * (z.square().mean(-1, keepdim=True)+1e-6).rsqrt() * scale).to(x.dtype)

    def forward(self, x):
        attn, residual = x.split([2048,1024], dim=-1)
        # Cached residual already includes the frozen attention output.
        residual = residual + F.linear(F.linear(attn.float(), self.attn_output.A),
                                       self.attn_output.B).to(x.dtype)
        h = self.norm(residual, self.pre)
        update = self.ffn_down(F.silu(self.ffn_gate(h)) * self.ffn_up(h))
        return self.norm(residual+update, self.post)


def dataset(cache, split):
    examples = list(records(split))
    digest = hashlib.sha256((system_instruction()+json.dumps(examples)).encode()).hexdigest()
    if (cache/(split+".sha")).read_text() != digest:
        raise ValueError("Re-encode after changing the dataset or prompt")
    shards = [load_file(path) for path in sorted(cache.glob(split+"-*.safetensors"))]
    x,y,g = [torch.cat([shard[k] for shard in shards]) for k in ("states","labels","groups")]
    if not torch.equal(g.unique(), torch.arange(len(examples))) or not torch.isfinite(x).all():
        raise ValueError("Missing or invalid cached examples")
    return x,y,g,examples


def save(model, out, epoch):
    tensors = {key: value.detach().cpu().contiguous() for key, value in model.named_parameters()}
    save_file(tensors, out/"adapter.safetensors",
              metadata={"revision": REVISION, "target": "orbit-bilingual-v2", "epoch": str(epoch)})


def fit(model, embedding, args, dtype):
    x,y,_,rows = dataset(args.cache,"train")
    vx,vy,_,valid = dataset(args.cache,"validation")
    # Training-only vocabulary with common nuisance tokens and random negatives.
    vocab = torch.cat([y, torch.arange(4096), torch.randint(len(embedding),(4096,))]).unique()
    classifier = embedding[vocab].to(device=args.device, dtype=dtype)
    labels = torch.searchsorted(vocab, y)
    print("Training",len(rows),"validation",len(valid),"tokens",len(y),"shortlist",len(vocab),flush=True)
    opt = torch.optim.AdamW(model.parameters(), lr=0.0006)
    history = []
    best = float("inf")
    for epoch in range(args.epochs+1):
        if epoch:
            for ids in torch.randperm(len(y)).split(1024):
                opt.zero_grad()
                h = model(x[ids].to(device=args.device,dtype=dtype))
                loss = F.cross_entropy(F.linear(h,classifier).float(),labels[ids].to(args.device))
                loss.backward()
                nn.utils.clip_grad_norm_(model.parameters(),1.0,error_if_nonfinite=True)
                opt.step()
        with torch.no_grad():
            score = full_scores(model,embedding,vx,vy,args.device,dtype,only_loss=True)
            history.append({"epoch":epoch,"validation_nll":score})
            print(history[-1], flush=True)
            if epoch and score < best:
                best = score
                save(model,args.out,epoch)
    (args.out/"training.json").write_text(json.dumps(history,indent=2)+"\n")
    if best >= history[0]["validation_nll"]:
        raise ValueError("Validation loss did not improve")


@torch.no_grad()
def full_scores(model,embedding,x,y,device,dtype,only_loss=False):
    z = torch.cat([model(batch.to(device=device,dtype=dtype)) for batch in x.split(1024)])
    y = y.to(device)
    best = torch.full((len(y),),-torch.inf,device=device)
    prediction = torch.zeros_like(y)
    denominator = best.clone()
    numerator = best.clone()
    for start in range(0,len(embedding),4096):
        block = embedding[start:start+4096].to(device=device,dtype=dtype)
        logits = F.linear(z,block).float()
        denom = logits.logsumexp(dim=1)
        denominator = torch.logaddexp(denominator,denom)
        ids = y-start
        actual = logits.gather(1,ids.clamp(0,len(block)-1).unsqueeze(1)).squeeze(1)
        numerator = torch.where((ids>=0)&(ids<len(block)),actual,numerator)
        if not only_loss:
            top,idx = logits.max(dim=1)
            prediction = torch.where(top>best,idx+start,prediction)
            best = torch.maximum(top,best)
    losses = (denominator-numerator).cpu()
    if not torch.isfinite(losses).all():
        raise ValueError("Non-finite evaluation")
    if only_loss:
        return losses.mean().item()
    return losses, (prediction==y).cpu()


def evaluate(model,embedding,args,dtype):
    x,y,groups,rows = dataset(args.cache,"test")
    report = []
    for tag in ("base","v1","v2"):
        if tag=="v1":
            old = load_file(Path(__file__).with_name("orbit-qa.safetensors"))
            with torch.no_grad():
                model.ffn_down.A.copy_(old["lora_A"])
                model.ffn_down.B.copy_(old["lora_B"])
        if tag=="v2":
            updates = load_file(args.out/"adapter.safetensors")
            if set(updates)!=set(dict(model.named_parameters())):
                raise ValueError("Missing adapter weights")
            model.load_state_dict(updates,strict=False)
        losses, correct = full_scores(model,embedding,x,y,args.device,dtype)
        for i,row in enumerate(rows):
            chosen = groups==i
            report.append(dict(model=tag,id=row["id"],lang=row["lang"],kind=row["kind"],
                               tokens=int(chosen.sum()),correct=int(correct[chosen].sum()),
                               exact=bool(correct[chosen].all()),nll=round(losses[chosen].mean().item(),6)))
        print(tag, "token accuracy",correct.float().mean().item(),"exact",sum(r["exact"] for r in report if r["model"]==tag),flush=True)
    (args.out/"scored.jsonl").write_text("".join(json.dumps(r)+"\n" for r in report),encoding="utf8")


def main():
    parser = argparse.ArgumentParser()
    for name in ("folder","cache","out"):
        parser.add_argument(name,type=Path)
    parser.add_argument("--device",default="cpu",choices=["xpu","cpu","cuda"])
    parser.add_argument("--epochs",default=3,type=int)
    parser.add_argument("--evaluate",action="store_true")
    args = parser.parse_args()
    torch.manual_seed(73)
    torch.set_num_threads(6)
    dtype = torch.float32 if args.device=="cpu" else torch.float16
    state = load_file(next(args.folder.glob("*.safetensors")))
    model = Readout(state,dtype).to(args.device)
    embedding = state["model.language_model.embed_tokens.weight"]
    print(args.device, sum(p.numel() for p in model.parameters()),"trainable parameters",flush=True)
    args.out.mkdir(parents=True,exist_ok=True)
    if args.evaluate:
        evaluate(model,embedding,args,dtype)
    else:
        fit(model,embedding,args,dtype)


if __name__=="__main__":
    main()
