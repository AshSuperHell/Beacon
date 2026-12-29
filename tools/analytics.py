"""Create aggregated offline data from public reports in build/ (PyMuPDF).
The app also parses NJUPT tables on device, using the exact same parser for both sources.
Do not export names, IDs or individual applicants' scores.
"""
from pathlib import Path
from collections import defaultdict, Counter
from statistics import quantiles, mean
import re
import html
import json
import pymupdf

assets = Path("app/src/main/assets")
cache = Path("build")
AI = "https://soai.sjtu.edu.cn/cn/show/456"
ME = "https://me.sjtu.edu.cn/YanJS/upload/2026tkssfsjggs.pdf"


def write(name, rows):
    (assets/name).write_text(json.dumps(rows, ensure_ascii=False, indent=1), encoding="utf8")


def tables(name):
    body = (cache/name).read_text(encoding="utf8").split("wp_articlecontent")[-1]
    for tr in re.findall("<tr.*?</tr>", body, re.S | re.I):
        cells = []
        for attr, text in re.findall(r"<td([^>]*)>(.*?)</td>", tr, re.I | re.S):
            span = re.search(r"""rowspan=["']?(\d+)""", attr)
            text = "".join(html.unescape(re.sub("<[^>]+>", "", text)).split())
            cells.append((int(span[1]) if span else 1, text))
        if cells:
            yield cells


# The five URLs and schema rules live in NanjingReports.kt.
for year in range(2022, 2027):
    table = ["<table>"]
    for cells in tables(f"nr{year}.html"):
        table.append("<tr>" + "".join(
            (f'<td rowspan="{n}">' if n > 1 else "<td>") + html.escape(s) + "</td>"
            for n, s in cells) + "</tr>")
    (assets/f"njupt-{year}.html").write_text("\n".join(table)+"</table>", encoding="utf8")

# HDU: append counts to existing statistics only when the official totals agree.
passes = {}
for year, file in [(2026,"hr.pdf"), (2025,"hr25.pdf"), (2024,"hr24.pdf")]:
    with pymupdf.open(cache/file) as doc:
        rows = doc[0].find_tables()[0].extract()
    summary = next(i for i,r in enumerate(rows) if r[0] == "全校合计")
    for col in (4, 5, 6):
        assert sum(int(r[col] or 0) for r in rows[1:summary]) == int(rows[summary][col])
    for r in rows[1:summary]:
        if r[0]:
            dept = r[0][:3]
        key = f"{dept}|{r[1][:6]}|{r[3]}|{year}"
        assert key not in passes
        passes[key] = {"applicants":int(r[4]), "national":int(r[5])}
        if r[6]:
            passes[key]["qualified"] = int(r[6])
write("hdu-passes.json", passes)

# SJTU: explicitly marked provisional admissions only. ME rejects have no program code.
scores = defaultdict(list)
samples = defaultdict(list)
catalog = json.loads((assets/"sjtu.json").read_text(encoding="utf8"))
codes = {p["code"] for p in catalog if p["dept"] == "020"}
with pymupdf.open(cache/"sme.pdf") as doc:
    total = 0
    for page in doc:
        rows = page.find_tables()[0].extract()
        assert rows[0][5] == "复试结果"
        for r in rows[1:]:
            total += 1
            assert r[5] in ("拟录取","不录取")
            if r[5] != "拟录取" or r[6][:6] not in codes or re.search("计划|专项|放弃", r[7] or ""):
                continue
            scores["020",r[6][:6]].append(int(r[2]))
    assert total == 286

for cells in tables("sai.html"):
    row = [value for _,value in cells]
    if row[0] == "085400" and row[5] == "全日制":
        assert row[9] in ("拟录取","不录取")
        x = int(row[6])
        assert int(row[7])+x == int(row[8])
        samples["531","085400"].append(x)
        if row[9] == "拟录取":
            scores["531","085400"].append(x)
assert len(samples["531","085400"]) == 24

output = []
for (dept, code), values in sorted(scores.items()):
    assert min(values)>0 and max(values)<=500
    q1, median, q3 = quantiles(values, n=4, method="inclusive")
    all_scores = samples[dept,code]
    def histogram(series):
        return Counter(x//10*10 for x in series)
    chosen, pool = histogram(values), histogram(all_scores)
    bands = [dict(start=start, selected=chosen[start], **({"total":pool[start]} if all_scores else {}))
             for start in sorted(chosen.keys() | pool.keys(), reverse=True)]
    output.append(dict(year=2026, school="上海交通大学", mode="全日制", dept=dept, code=code,
        scope="拟录取公示", url=ME if dept=="020" else AI, admitted=len(values),
        interviewed=len(all_scores) or None, bands=bands,
        scores=dict(count=len(values), min=min(values), max=max(values), q1=q1, median=median,
                    q3=q3, mean=round(mean(values),1))))
    print(dept,code,output[-1]["scores"],len(all_scores))
write("outcomes.json", output)
