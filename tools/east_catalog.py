"""Build bundled HDU and NJUPT snapshots from official XLS/PDF files (xlrd + pymupdf).
Run from Beacon. Files under build/ are the attachments on the pages below.
The Android app reads the resulting JSON locally and parses cutoff pages itself.
"""
from pathlib import Path
from collections import Counter
import json
import re
import pymupdf
import xlrd

HDU = "杭州电子科技大学"
NJU = "南京邮电大学"
H_PAGE = "https://grs.hdu.edu.cn/2026/0929/c13497a301001/page.htm"
N_PAGE = "https://yzb.njupt.edu.cn/2026/0930/c7795a309245/page.htm"
H_FILES = "https://grs.hdu.edu.cn/_upload/article/files/5c/06/383e4fad40fb80292f0632927165/"
H_PLAN = H_FILES + "0c6dd461-06e5-485e-a8cb-aea791618009.xls"
N_PLAN = "https://yzb.njupt.edu.cn/_upload/article/files/b3/8f/7ff64f554c768c38a836aac57b79/dbcdf82c-ae2f-4380-9d33-5685f489feaf.pdf"
REPORTS = {
    2026: ("hr.pdf", "bb749fd9-7a99-4f41-ba77-9c00b1b112f0.pdf"),
    2025: ("hr25.pdf", "b961454b-e175-4373-8730-48f4e794734b.pdf"),
    2024: ("hr24.pdf", "3e583111-ca16-4984-bac9-b3c8c1b9c306.pdf"),
}
out = Path("app/src/main/assets")
programs = {}


def project(school, department, subject, mode, plan, degree):
    dept, college = department[:3], department[3:]
    code, name = subject[:6], subject[6:]
    assert re.fullmatch(r"\d{3}", dept) and re.fullmatch(r"[0-9A-Z]{6}", code)
    assert name and college and plan > 0 and mode in ("全日制", "非全日制")
    hdu = school == HDU
    key = (school, dept, code, mode)
    p = programs.setdefault(key, dict(school=school, year=2027, area="浙江" if hdu else "江苏",
        dept=dept, college=college, code=code, name=name, mode=mode, degree=degree, plan=plan,
        planScope="专业拟招" if hdu else "院系拟招", tracks=[], lines=[], admissions=[],
        catalogUrl=H_PAGE if hdu else N_PAGE, planUrl=H_PLAN if hdu else N_PLAN))
    assert p["plan"] == plan
    if p["name"] != name:
        assert code == "085400" and dept in ("005", "020")
        p["name"] = "电子信息"
    return p


def clean(value):
    return "".join((value or "").split())


sheet = xlrd.open_workbook("build/h.xls").sheet_by_index(0)
for i in range(3, sheet.nrows):
    r = sheet.row_values(i)
    p = project(HDU, clean(r[0]), clean(r[1]), r[4][3:], int(r[8]), r[2][0]+"硕")
    note = "复试范围　" + r[10] + ("\n同等学力加试　" + r[11] if r[11] else "")
    p["tracks"].append(dict(name=r[3], exam=clean(r[9]), note=note))

for year, (file, attachment) in REPORTS.items():
    with pymupdf.open("build/" + file) as doc:
        table = doc[0].find_tables()[0].extract()
    summary = next(i for i, r in enumerate(table) if r[0] == "全校合计")
    for col in (4, 7, 8, 9, 10):
        assert sum(int(row[col] or 0) for row in table[1:summary]) == int(table[summary][col]), (year, col)
    for r in table[1:summary]:
        if r[0]:
            department = clean(r[0])
        p = programs.get((HDU, department[:3], clean(r[1])[:6], clean(r[3])))
        if not p:
            continue
        total = int(r[7])
        assert total == sum(int(v or 0) for v in r[8:11])
        record = dict(year=year, url=H_FILES+attachment, scope="全口径", applicants=int(r[4]),
                      admitted=total, firstChoice=int(r[9] or 0), transfers=int(r[10] or 0),
                      recommended=int(r[8] or 0), college=department[3:])
        if all(r[11:14]):
            high, low, mean = map(int, r[11:14])
            assert low <= mean <= high <= 500
            record.update(low=low, high=high, mean=mean)
        assert not any(a["year"] == year for a in p["admissions"])
        p["admissions"].append(record)

with pymupdf.open("build/n.pdf") as doc:
    tables = [page.find_tables()[0].extract() for page in doc]
for table in tables:
    header = table[0][0].splitlines()
    dept = clean(header[0])
    quotas = {k: int(v) for k, v in re.findall(r"(非?全日制)(\d+)人", clean(header[1]))}
    modes_seen = set()
    for row in table[2:]:
        if dept.startswith("026"):
            row = row[1:]
        title, exam, retest, extra, *other = map(clean, row)
        modes = ["全日制"]
        if "（非全日制）" in title:
            modes = ["非全日制"]
        elif "（全日制、非全日制）" in title:
            modes += ["非全日制"]
        title = re.sub(r"（(?:全日制、)?非全日制）|[●★]", "", title)
        code = title[:6]
        parts = re.split(r"(\d{2})", title[6:])
        assert len(parts) >= 3 and exam.startswith("①"), title
        name = parts[0]
        note = "复试　" + retest
        if extra:
            note += "\n同等学力加试　" + (row[3] or "").replace("\n", "、")
        if other and other[0]:
            note += "\n" + other[0]
        for mode in modes:
            modes_seen.add(mode)
            p = project(NJU, dept, code+name, mode, quotas[mode], "专硕" if code[2] in "56" else "学硕")
            for number, track in zip(parts[1::2], parts[2::2]):
                prefix = name + " " if code == "085400" and dept[:3] in ("005", "020") else ""
                p["tracks"].append(dict(name=number+" "+prefix+track, exam=exam, note=note))
    assert modes_seen == quotas.keys(), dept

for school in (HDU, NJU):
    ps = [p for p in programs.values() if p["school"] == school]
    print(school, len(ps), Counter(p["mode"] for p in ps), len(set(p["dept"] for p in ps)),
          sum(len(p["tracks"]) for p in ps), Counter(a["year"] for p in ps for a in p["admissions"]))
    print("plans", sum(p["plan"] for p in ps) if school == HDU else
          sum({(p["dept"],p["mode"]):p["plan"] for p in ps}.values()))
    for p in ps:
        assert p["tracks"] and all(t["name"] and t["exam"] for t in p["tracks"])
        assert len(set(t["name"] for t in p["tracks"])) == len(p["tracks"]), p["code"]
(out/"east.json").write_text(json.dumps(list(programs.values()), ensure_ascii=False, indent=1), encoding="utf8")

# Store only published table cells. The same Android parser handles bundled and live pages.
import html
for key in ("h", "n"):
    body = Path("build/"+key+"l.html").read_text(encoding="utf8").split("wp_articlecontent")[-1]
    rows = []
    for tr in re.findall("<tr.*?</tr>", body, re.S):
        cells = [clean(html.unescape(re.sub("<[^>]+>", "", c))) for c in re.findall("<td.*?</td>", tr, re.S)]
        if len(cells) >= 5:
            rows.append(cells)
    (out/("hdu" if key == "h" else "njupt")).with_suffix(".json").write_text(
        json.dumps(rows, ensure_ascii=False), encoding="utf8")
