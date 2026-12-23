"""Unattended smoke test of the release APK itself (fresh disposable emulator; no account).
Uses only the actual accessibility hierarchy, public results and screen captures.
"""
import json
import re
import subprocess as sp
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("ui-evidence")
OUT.mkdir(exist_ok=True)
PKG = "zed.rainxch.githubstore.cardtranslate"
ACT = "zed.rainxch.githubstore.MainActivity"
HAN = re.compile(r"[\u3400-\u9fff]")
R = {}
def adb(*args, timeout=25):
    return sp.check_output(["adb", *args], timeout=timeout)
def shell(*args):
    return adb("shell", *args).decode("utf-8", "replace")
def dump():
    shell("uiautomator", "dump", "--compressed", "/sdcard/komi-ui.xml")
    return ET.fromstring(adb("exec-out","cat","/sdcard/komi-ui.xml"))
def label(node):
    return node.get("text") or node.get("content-desc") or ""
def tap(node):
    nums=[int(i) for i in re.findall(r"\d+", node.get("bounds",""))]
    if len(nums)!=4: return False
    x,y=(nums[0]+nums[2])//2,(nums[1]+nums[3])//2
    shell("input","tap",str(x),str(y));time.sleep(1)
    return True
def choose(names, wait=10, dismiss=True):
    end=time.monotonic()+wait
    while time.monotonic()<end:
        try: root=dump()
        except (sp.SubprocessError,ET.ParseError): time.sleep(1);continue
        ns=list(root.iter("node"))
        if dismiss:
            got=next((n for n in ns if label(n).strip() in ("知道了","Got it","Not now","稍后","暂不")),None)
            if got is not None:tap(got);continue
        for name in names:
            matches=[n for n in ns if label(n).strip().lower()==name.lower()]
            if matches:
                return tap(matches[-1])
        time.sleep(1)
    return False
def capture(tag):
    root=dump()
    (OUT/(tag+".png")).write_bytes(adb("exec-out","screencap","-p"))
    ET.ElementTree(root).write(OUT/(tag+".xml"),encoding="utf-8")
    return [label(n) for n in root.iter("node") if label(n)]
def content(tag):
    # Not a toolbar/status assertion: require Chinese prose in a publicly listed card, not labels.
    if tag=="search-wox":
        predicate=lambda labels: any("wox"==s.strip().lower() for s in labels) and any("启动器" in s and len(s)>5 for s in labels)
    else:
        predicate=lambda labels: any(len(HAN.findall(s))>=8 and len(s)>13 and not any(x in s for x in ("重试","网络","加载","连接失败","重新加载","请检查")) for s in labels)
    deadline=time.monotonic()+18
    while True:
        labels=capture(tag)
        if predicate(labels):
            R[tag]={"checked":True,"visible_text":labels};return
        if time.monotonic()>=deadline:
            R[tag]={"checked":False,"visible_text":labels};return
        time.sleep(2)
def open_search():
    if not choose(["搜索","Search","搜索项目","搜索仓库","Search repositories","搜索 GitHub"],wait=6):
        # Some themes put the launcher in an editable text field, not the bottom navigation.
        root=dump()
        e=next((n for n in root.iter("node") if n.get("class")=="android.widget.EditText" or "搜索" in label(n)),None)
        if e is None:return False
        tap(e)
    root=dump()
    e=next((n for n in root.iter("node") if n.get("class")=="android.widget.EditText"),None)
    if e is None:return False
    tap(e);shell("input","text","Wox");shell("input","keyevent","66");return True

apk=next(Path("install-apk").glob("*.apk"))
adb("install","-r",str(apk),timeout=90)
shell("cmd","locale","set-app-locales",PKG,"--user","0","--locales","zh-CN")
shell("am","start","-W","-n",PKG+"/"+ACT)
time.sleep(5)
choose(["发现","Explore"],wait=9)
content("discovery")
if choose(["排行榜","Top Charts"],wait=10):
    for names,tag in [(["趋势","Trending"],"charts-trending"),(["新发布","New"],"charts-new"),(["热门","Popular"],"charts-popular")]:
        if choose(names,wait=4):content(tag)
        else:R[tag]={"checked":False,"reason":"tab not exposed"}
if choose(["发现","Explore"],wait=4):
    if choose(["工具","Tools"],wait=4):content("tools")
    if open_search():content("search-wox")
capture("last-screen")
(OUT/"release-ui.json").write_text(json.dumps(R,ensure_ascii=False,indent=2))
print({tag:r["checked"] for tag,r in R.items()}, flush=True)
if not R.get("search-wox",{}).get("checked") and not any(v["checked"] for k,v in R.items() if k.startswith("charts-")):
    raise SystemExit("No verifiable translated card in search/charts; inspect real captures, do not claim UI success.")
