"""Generate the local university directory. Requires xlrd and pymupdf."""
import json
import re
import time
from pathlib import Path
from urllib.request import urlopen

import pymupdf
import xlrd

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / "build"
MOE = "https://www.moe.gov.cn/"
CHSI = "https://yz.chsi.com.cn"
ALIASES = {
    "国防科学技术大学": "国防科技大学", "第二军医大学": "海军军医大学",
    "第四军医大学": "空军军医大学", "上海体育学院": "上海体育大学",
    "中国石油大学": "中国石油大学（华东）", "中国地质大学": "中国地质大学（武汉）"
}

def fetch(file, url):
    path = CACHE / file
    if not path.exists():
        time.sleep(1)
        with urlopen(url, timeout=20) as response:
            path.write_bytes(response.read())
    return path.read_bytes()

def historical(tag, url):
    data = fetch(tag + ".html", MOE + url).decode()
    cells = [re.sub(r"<[^>]+>|\s+", "", c) for c in re.findall(r"<td.*?</td>", data, re.S)]
    return {ALIASES.get(n, n) for n in cells[cells.index("北京大学"):] if n}

def disciplines():
    path = CACHE / "double.txt"
    if not path.exists():
        doc = fetch("double.pdf", MOE + "srcsite/A22/s7065/202202/W020220214318455516037.pdf")
        path.write_text("".join(page.get_text() for page in pymupdf.open(stream=doc, filetype="pdf")), encoding="utf8")
    content = path.read_text(encoding="utf8")
    matches = re.findall(r"^([^：\n]+)：(.*?)(?=^[^：\n]+：|\Z)", content, re.S | re.M)
    return {ALIASES.get(name, name): "".join(detail.split()) for name, detail in matches}

def units():
    host = CHSI + "/zsb/listSchoolBySsdm--Ssdm-"
    regions = dict(re.findall(r'Ssdm-(\d{2}).dhtml">([^<]+)', fetch("11.html", host+"11.dhtml").decode()))
    regions["11"] = "北京"
    assert len(regions) == 31
    for code, region in regions.items():
        first = fetch(code+".html", host+code+".dhtml").decode()
        offsets = sorted(set(re.findall(r",start-([1-9]\d*)\.dhtml", first)))
        pages = [first] + [fetch(f"{code},start-{o}.html", f"{host}{code},start-{o}.dhtml").decode() for o in offsets]
        for page in pages:
            for url, name in re.findall(r'href="(/sch/listBulletin--schId-[^"]+)"[^>]*>([^<]+)', page):
                name = name.strip().replace("(", "（").replace(")", "）")
                yield name, region, CHSI + url

def generate():
    CACHE.mkdir(exist_ok=True)
    elite = historical("985", "srcsite/A22/s7065/200612/t20061206_128833.html")
    key = historical("211", "srcsite/A22/s7065/200512/t20051223_82762.html")
    key.update(["中国矿业大学（北京）", "中国地质大学（北京）", "中国石油大学（北京）"])
    subjects = disciplines()
    book = fetch("moe.xls", MOE + "jyb_xxgk/s5743/s5744/202606/W020260618416094865984.xls")
    sheet = xlrd.open_workbook(file_contents=book).sheet_by_index(0)
    schools = {}
    for serial, name, code, owner, city, level, _ in map(sheet.row_values, range(3, sheet.nrows)):
        if not name:
            region = re.split("省|市|自治区|壮族|回族|维吾尔", str(serial))[0]
        elif level == "本科":
            schools[name] = dict(name=name, area=region, city=city, owner=owner, identifier=str(int(code)))
    assert len(schools) == 1412
    for name, area, url in units():
        schools.setdefault(name, dict(name=name, area=area))["url"] = url
    assert len(elite) == 39 and elite <= key and key <= schools.keys(), key - schools.keys()
    assert len(subjects) == 147 and subjects.keys() <= schools.keys()
    for name, info in schools.items():
        if name in elite:
            info["tier"] = "985"
        elif name in key:
            info["tier"] = "211"
        elif "identifier" in info:
            info["tier"] = "双非"
        else:
            info["tier"] = "其他单位"
        if name in subjects:
            info["subjects"] = subjects[name]
    print(len(schools), len(key), len(subjects.keys() - key), sum("url" in s for s in schools.values()))
    return list(schools.values())

if __name__ == "__main__":
    (ROOT / "app/src/main/assets/schools.json").write_text(
        json.dumps(generate(), ensure_ascii=False, indent=2), encoding="utf8")
