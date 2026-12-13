"""Build a Beacon pack from SJTU's public catalogue and plan tables."""
import html
import json
import re
from pathlib import Path
from urllib.request import urlopen

BASE = "https://yzb.sjtu.edu.cn/post/"
SOURCES = {
    2022: "202203/20220314/2172774166",
    2023: "202303/20230313/2265890399",
    2024: "202403/20240313/2293269707",
    2025: "202503/20250313/2293357812",
    2026: "202603/20260316/2293450495",
}
# Manually checked against the annual school tables. Tuple order: total, four papers.
LINES = {
    "08": [(325,55,55,80,80),(315,50,50,75,75),(300,50,45,65,65),(310,50,50,65,65),(315,50,50,75,75)],
    "07": [(315,55,55,80,85),(315,50,50,80,80),(300,50,50,70,70),(315,50,50,75,75),(315,50,50,75,75)],
    "0251": [(390,55,60,90,90),(360,55,60,90,90),(340,55,55,90,80),(370,55,60,90,90),(370,55,55,90,90)],
    "0252": [(400,55,60,120,115),(365,55,60,100,100),(375,55,55,100,100),(380,55,60,100,100),(390,55,55,100,100)],
    "035101": [(357,55,55,90,90),(345,55,55,90,90),(343,55,55,90,90),(340,55,55,90,90),(350,55,55,90,90)],
    "0202": [(385,55,60,90,90),(350,55,60,90,90),(340,55,55,90,90),(375,55,60,90,90),(350,55,55,90,85)],
    "03": [(340,55,55,85,85),(370,55,55,90,90),(360,55,55,90,90),(370,55,55,90,90),(345,55,55,90,90)],
    "09": [(310,55,55,80,80),(300,50,50,70,70),(300,50,45,80,80),(300,50,50,70,70),(300,50,50,80,80)],
    "095": [(300,55,55,80,80),(300,50,50,70,70),(300,50,45,80,80),(300,50,50,70,70),(300,50,50,80,80)],
    "1253": [(248,120,60),(250,120,60),(244,120,60),(250,120,60),(263,120,60)],
}

def rows(page):
    with urlopen(BASE + str(page), timeout=25) as response:
        document = response.read().decode("utf-8")
    carry = {}
    for row in re.findall(r"<tr\b.*?</tr>", document, re.S | re.I):
        values = {i: value for i, (count, value) in carry.items()}
        carry = {i: (count-1, value) for i, (count, value) in carry.items() if count > 1}
        col = 0
        for attr, body in re.findall(r"<td\b([^>]*)>(.*?)</td>", row, re.S | re.I):
            while col in values:
                col += 1
            value = html.unescape(re.sub("<[^>]*>", "", body))
            values[col] = re.sub(r"\s+", "", value)
            span = re.search(r'rowspan="(\d+)"', attr)
            if span and int(span[1]) > 1:
                carry[col] = (int(span[1])-1, values[col])
            col += 1
        yield [values[i] for i in sorted(values)]

def scores(code):
    if code == "035102":
        return []
    series = next((LINES[k] for k in sorted(LINES, key=len, reverse=True) if code.startswith(k)), [])
    return [
        dict(year=year, total=line[0], papers=" / ".join(map(str, line[1:])),
             url=f"https://yz.chsi.com.cn/kyzx/fsfsx34/{source}.html")
        for (year, source), line in zip(SOURCES.items(), series)
        if not (code.startswith("0862") and year < 2024)
    ]

def build():
    directory = list(rows(3772))
    plans = list(rows(3808))
    assert directory[0][5] == "考试科目" and plans[0][-1] == "统考招生计划"
    programs = []
    for dept, college, code, name, number in plans[1:]:
        tracks = []
        for unit, _, subject, track, mode, exam, note in directory[1:]:
            if unit[:3] != dept or subject[:6] != code or mode != "(1)全日制":
                continue
            if any(token in track + exam for token in ["推免", "单考", "单独考试"]):
                continue
            tracks.append(dict(name=track, exam=exam, note=note))
        if not tracks:
            raise ValueError((college, name, code))
        programs.append(dict(school="上海交通大学", area="上海", year=2027, dept=dept,
                             college=college, code=code, name=name, mode="全日制",
                             degree="专硕" if code[2] in "56" else "学硕",
                             plan=int(number), tracks=tracks, lines=scores(code),
                             catalogUrl=BASE+"3772", planUrl=BASE+"3808"))
    print(len(programs), "programs,", sum(p["plan"] for p in programs), "seats")
    return sorted(programs, key=lambda p: -p["plan"])

if __name__ == "__main__":
    output = Path(__file__).resolve().parents[1] / "app/src/main/assets/sjtu.json"
    output.write_text(json.dumps(build(), ensure_ascii=False, indent=2), encoding="utf-8")
