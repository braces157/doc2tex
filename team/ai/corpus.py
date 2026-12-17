"""Rebuild the bilingual evidence corpus using fictional records only."""
import hashlib
import json
from random import Random
from pathlib import Path

# Entity pools are disjoint across train, validation and test.
PEOPLE = [
    "Hà Anh|Lan Phương|Minh Đức|Quốc Anh|Thảo Vy|Tuấn Kiệt|Thanh Tâm|Linh Chi|Jade Walker|Ava Lee|Patrick Ellis|Mateo Díaz|Imani Hall|Sunita Patel|Rosa Lee|Bao Nguyen",
    "Gia Hân|Bích Ngọc|Nhật Minh|Sam Day|Owen Park|Nina Kim",
    "Bảo Châu|Huy Hoàng|Phúc An|Ngọc Trâm|Khánh Linh|Trí Dũng|Ella Davis|Chloe Jones|Anil Gupta|Olivia Ray|Anna May|Omar Tan",
]
PLACES = [
    "Hall A|Garden Room|East Annex|Auditorium 2|Phòng Sen|Sân Đông|Sảnh Trúc|Tầng 6|Harper Center|Blue Lake|Khu C|Library West",
    "Vườn Sau|Nhà Đỏ|Guild Room|Meeting Point C",
    "Tòa Hồng|Sân Chính|Phòng Mộc|Khán phòng 3|Silver Theater|Old School|Miller Library|The Pier",
]
PROJECTS = [
    "Ember Grove Lantern Willow Sunset Fern Comet Cypress Monarch Evergreen Summit Zephyr Horizon Autumn Lake Raven",
    "Mist Coral Opal Starling",
    "Oasis Quartz Mango Mica Cliff Maple Pebble Violet",
]
TOPICS = [
    ("registration", "đăng ký"), ("catering", "ăn uống"), ("audio equipment", "thiết bị âm thanh"),
    ("mentoring", "cố vấn"), ("volunteer transport", "xe đưa đón"), ("customer interviews", "phỏng vấn khách hàng"),
    ("supplier onboarding", "tiếp nhận nhà cung cấp"), ("equipment returns", "hoàn trả thiết bị"),
    ("video production", "sản xuất video"), ("grant applications", "hồ sơ tài trợ"),
    ("stage lighting", "ánh sáng sân khấu"), ("accessibility", "hỗ trợ tiếp cận"),
    ("staff training", "đào tạo nhân viên"), ("ticket printing", "in vé"),
    ("rehearsals", "diễn tập"), ("press coverage", "truyền thông"),
]
# Each tuple is (answer key, English sentence, question, Vietnamese sentence, question).
PATTERNS = {
    "owner": ("person", "{person} is responsible for {topic}.", "Who handles {topic}?",
              "{person} phụ trách {topic}.", "Ai phụ trách {topic}?"),
    "location": ("place", "The team meets at {place}.", "Where is the team meeting?",
                 "Nhóm sẽ họp tại {place}.", "Nhóm họp ở đâu?"),
    "deadline": ("date", "Submit the {topic} report by {date}.", "When is the {topic} report due?",
                 "Nộp báo cáo {topic} trước ngày {date}.", "Hạn nộp báo cáo {topic} là ngày nào?"),
    "time": ("time", "Doors open at {time}.", "What time do the doors open?",
             "Cửa mở lúc {time}.", "Mấy giờ mở cửa?"),
    "budget": ("amount", "The approved budget for {topic} is {amount}.", "How much can we spend on {topic}?",
               "Ngân sách đã duyệt cho {topic} là {amount}.", "Kinh phí dành cho {topic} là bao nhiêu?"),
    "notice": ("notice", "Cancellation requires {notice} of written notice.", "How much cancellation notice is required?",
               "Phải thông báo bằng văn bản trước {notice} khi hủy.", "Cần báo trước bao lâu để hủy?"),
    "decision": ("choice", "The committee chose {choice} for {topic}.", "Which supplier did we pick for {topic}?",
                 "Ban tổ chức đã chọn {choice} cho {topic}.", "Nhà cung cấp nào được chọn cho {topic}?"),
    "absent": (None, "{person} requested a quote for {topic}.", "What is the confirmed price of {topic}?",
               "{person} đã yêu cầu báo giá cho {topic}.", "Giá đã chốt cho {topic} là bao nhiêu?"),
}
TEST_WORDING = {
    "owner": ("Who do I contact about {topic}?", "Tôi nên liên hệ với ai về {topic}?"),
    "location": ("Which venue should we go to?", "Địa điểm cuộc họp là chỗ nào?"),
    "deadline": ("What is the last day to send the {topic} report?", "Khi nào phải gửi báo cáo {topic}?"),
    "time": ("When can attendees enter?", "Lúc nào khách được vào?"),
    "budget": ("What is the spending limit for {topic}?", "Mức chi tối đa cho {topic} là bao nhiêu?"),
    "notice": ("How early must we give notice to cancel?", "Muốn hủy thì cần thông báo trước bao nhiêu ngày?"),
    "decision": ("Who won the {topic} contract?", "Đơn vị nào trúng hợp đồng {topic}?"),
    "absent": ("How much did we agree to pay for {topic}?", "Hai bên đã thống nhất trả bao nhiêu cho {topic}?"),
}
SPLITS = {"train": (0, 200), "validation": (1, 8), "test": (2, 20)}


def records(split):
    group, count = SPLITS[split]
    rng = Random(940 + group)
    seen = set()
    for vi in range(2):
        for topic_id, (kind, (key, *templates)) in enumerate(PATTERNS.items()):
            sentence, question = templates[2*vi:2*vi+2]
            if split == "test":
                question = TEST_WORDING[kind][vi]
            for i in range(count):
                project = rng.choice(PROJECTS[group].split()) + "-" + str(300*group + i + 1)
                values = dict(person=rng.choice(PEOPLE[group].split("|")), place=rng.choice(PLACES[group].split("|")),
                              topic=rng.choice(TOPICS)[vi], date=f"202{7+group}-{rng.randint(1,12):02}-{rng.randint(1,28):02}",
                              time=f"{rng.randint(7,21):02}:{rng.choice([0,15,30,45]):02}",
                              amount=f"{rng.randint(5,99)*50} USD",
                              notice=str(rng.randint(3,90)) + (" ngày" if vi else " days"),
                              choice=rng.choice(PROJECTS[group].split()) + " Studio")
                quote = sentence.format(**values)
                title = ("Biên bản " if vi else "Minutes ") + project
                context = title + "\n" + quote
                if i % 3 == 1:
                    context += " " + ("Họp lại vào thứ Sáu." if vi else "We reconvene on Friday.")
                passages = [context]
                if i % 4:
                    other = ("Lưu trữ" if vi else "Archive") + " " + project
                    unrelated = ("Chốt danh sách vào thứ Tư." if vi else "The roster closes on Wednesday.")
                    passages.insert(rng.randrange(2), other + "\n" + unrelated)
                if i % 4 == 3:
                    passages.insert(rng.randrange(3), ("Ghi chú\nBản nháp được lưu." if vi else "Notes\nA draft is on file."))
                index = passages.index(context)+1
                data = {"question": question.format(**values), "passages": dict(enumerate(passages, 1))}
                claims = [{"source": index, "quote": quote, "text": values[key]}] if key else []
                prompt = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
                target = json.dumps({"claims": claims}, ensure_ascii=False, separators=(",", ":"))
                if prompt in seen or (key and values[key] not in quote):
                    raise ValueError("Duplicate prompt or unsupported fact")
                seen.add(prompt)
                yield {"id": f"{split}-{vi}-{topic_id}-{i}", "lang": "vi" if vi else "en",
                       "kind": kind, "prompt": prompt, "target": target}


if __name__ == "__main__":
    all_prompts = set()
    for split in SPLITS:
        rows = list(records(split))
        prompts = {r["prompt"] for r in rows}
        assert not (all_prompts & prompts)
        all_prompts.update(prompts)
        content = "".join(json.dumps(row, ensure_ascii=False)+"\n" for row in rows).encode()
        print(split, len(rows), hashlib.sha256(content).hexdigest())
        path = Path(__file__).parents[1]/"target"/"corpus"
        path.mkdir(parents=True, exist_ok=True)
        (path/(split+".jsonl")).write_bytes(content)
