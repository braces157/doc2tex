"""Synthetic project notes. No workspace data or benchmark answers enter training."""
import json
from pathlib import Path
from textwrap import dedent

def system_instruction():
    java = Path(__file__).parents[1] / "src/main/java/dev/doc2tex/team/OrbitAssistant.java"
    source = java.read_text(encoding="utf8").split("List<OrbitAssistant.Claim> summarize(", 1)[1]
    return dedent(source.split('"""')[1]).lstrip("\n")

def examples():
    people = ["Noor Blake", "Ben Ortiz", "June Reed", "Arun Shah", "Eva Roy", "Tara Bell", "David Yu", "Kim Patel"]
    topics = ["speaker travel", "costume returns", "catering", "poster design",
              "first aid supplies", "badge printing", "lighting", "bike storage"]
    venues = ["Juniper Court", "Amber Cafe", "Summit House", "Oak Studio",
              "West Pier", "Quartz Room", "Harbor Plaza", "Foundry Park"]
    activities = ["lunch", "the team briefing", "the safety drill", "orientation",
                  "the dress fitting", "the interview", "the closing party", "the auction"]
    for i, (name, topic, place, activity) in enumerate(zip(people, topics, venues, activities)):
        time = f"{10+i}:{15 if i%2 else 30}"
        count = str(17+6*i)
        rows = [
            (f"Who is in charge of {topic}?", f"{name} leads {topic}.", name),
            (f"Where is {activity}?", f"We will meet at {place} for {activity}.", place),
            (f"When does {activity} start?", f"The start time for {activity} is {time}.", time),
            (f"How many badges were printed for {activity}?", f"We printed {count} badges for {activity}.", count),
            (f"Who should I contact about {topic}?", f"For {topic}, contact {name}.", name),
            (f"How much does {activity} cost?", f"{name} is organizing {activity}.", None),
        ]
        for j, (question, sentence, answer) in enumerate(rows):
            distractor = f"{people[(i+1)%8]} opens the main office at 08:00."
            body = sentence if i%2 else sentence + " " + distractor
            passages = [f"Schedule {i+1}\n{body}"]
            index = 1
            if i%3:
                passages.insert((i+j)%2, "Office hours\n"+distractor)
                index = 2-(i+j)%2
            data = {"question": question, "passages": dict(enumerate(passages, 1))}
            if j%2:
                data = dict(reversed(list(data.items())))
            claims = [] if not answer else [{"source": index, "quote": sentence, "text": answer}]
            yield json.dumps(data, separators=(",", ":")), json.dumps({"claims": claims}, separators=(",", ":"))
