#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""长夜听雪 · 真机 UI 自动化小助手（封装 adb + uiautomator，减少来回 dump/tap）

自动选择设备：优先真机（非 emulator），也可用环境变量 ANDROID_SERIAL 或 --serial 指定。

常用：
  python _ui.py install                      安装最新 APK（优先 release，其次 debug）
  python _ui.py launch                       重启并打开应用
  python _ui.py nodes [--all]                列出可交互/带文字节点（默认只列有 text/desc 的）
  python _ui.py tap <文字或描述> [--index N]  精确匹配点击（找不到再尝试包含匹配）
  python _ui.py tapxy <x> <y>                坐标点击
  python _ui.py wait <文字或描述> [--timeout 8] 轮询等待节点出现
  python _ui.py type <ASCII文字>              输入文字（空格自动转 %s）
  python _ui.py key <键码>                    如 4=返回 3=Home 66=回车
  python _ui.py back                         返回键
  python _ui.py swipe <x1> <y1> <x2> <y2> [ms]
  python _ui.py long <x> <y> [ms]            长按
  python _ui.py shot <out.png>               截图到本地文件
  python _ui.py shell <命令...>              透传 adb shell
"""
import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "com.nocturne.snow"
ACTIVITY = f"{APP}/.MainActivity"
BOUNDS_RE = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def pick_serial(cli_serial=None):
    if cli_serial:
        return cli_serial
    env = os.environ.get("ANDROID_SERIAL")
    if env:
        return env
    out = subprocess.run(["adb", "devices"], capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
    devs = []
    for line in out.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            devs.append(parts[0])
    for d in devs:
        if not d.startswith("emulator-"):
            return d
    return devs[0] if devs else None


SERIAL = None


def adb(*args, binary=False, timeout=30):
    cmd = ["adb", "-s", SERIAL] + list(args)
    r = subprocess.run(cmd, capture_output=True, timeout=timeout)
    if binary:
        return r.stdout
    return r.stdout.decode("utf-8", errors="replace")


def dump_nodes():
    for _ in range(3):
        out = adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        if "dumped" in out or "UI hierchary" in out:
            break
        time.sleep(0.3)
    xml_text = adb("exec-out", "cat", "/sdcard/ui.xml")
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    nodes = []
    for n in root.iter("node"):
        b = BOUNDS_RE.match(n.attrib.get("bounds", ""))
        if not b:
            continue
        x1, y1, x2, y2 = map(int, b.groups())
        text = n.attrib.get("text", "")
        desc = n.attrib.get("content-desc", "")
        cls = n.attrib.get("class", "").split(".")[-1]
        nodes.append({
            "text": text,
            "desc": desc,
            "cls": cls,
            "x": (x1 + x2) // 2,
            "y": (y1 + y2) // 2,
            "x1": x1, "y1": y1, "x2": x2, "y2": y2,
            "clickable": n.attrib.get("clickable") == "true",
            "enabled": n.attrib.get("enabled") == "true",
            "focused": n.attrib.get("focused") == "true",
        })
    return nodes


def find(nodes, query, index=0, exact=True):
    hits = [n for n in nodes if n["text"] == query or n["desc"] == query]
    if not hits and exact:
        hits = [n for n in nodes if query in n["text"] or query in n["desc"]]
    if not hits:
        hits = [n for n in nodes if query in n["text"] or query in n["desc"]]
    if not hits:
        return None
    if index < 0 or index >= len(hits):
        return None
    return hits[index]


def cmd_nodes(args):
    nodes = dump_nodes()
    shown = 0
    for i, n in enumerate(nodes):
        if not args.all and not (n["text"] or n["desc"]):
            continue
        label = n["text"] or n["desc"]
        if len(label) > 60:
            label = label[:57] + "..."
        print(f"{i:>3} ({n['x']:>4},{n['y']:>4}) [{n['cls']}] {'C' if n['clickable'] else '-'}"
              f"{'' if n['enabled'] else '!'} text={n['text'][:40]!r} desc={n['desc'][:40]!r}")
        shown += 1
    if shown == 0:
        print("(no text/desc nodes)")


def cmd_tap(args):
    nodes = dump_nodes()
    n = find(nodes, args.query, args.index)
    if n is None:
        print(f"NOT FOUND: {args.query!r}")
        sys.exit(1)
    adb("shell", "input", "tap", str(n["x"]), str(n["y"]))
    print(f"tapped ({n['x']},{n['y']}) text={n['text']!r} desc={n['desc']!r}")


def cmd_wait(args):
    deadline = time.time() + args.timeout
    while time.time() < deadline:
        nodes = dump_nodes()
        n = find(nodes, args.query)
        if n is not None:
            print(f"found ({n['x']},{n['y']}) text={n['text']!r} desc={n['desc']!r}")
            return
        time.sleep(0.4)
    print(f"TIMEOUT waiting {args.query!r}")
    sys.exit(1)


def main():
    global SERIAL
    p = argparse.ArgumentParser()
    p.add_argument("--serial")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("install")
    sub.add_parser("launch")
    sub.add_parser("back")

    q = sub.add_parser("nodes")
    q.add_argument("--all", action="store_true")

    q = sub.add_parser("tap")
    q.add_argument("query")
    q.add_argument("--index", type=int, default=0)

    q = sub.add_parser("tapxy")
    q.add_argument("x"); q.add_argument("y")

    q = sub.add_parser("wait")
    q.add_argument("query")
    q.add_argument("--timeout", type=float, default=8.0)

    q = sub.add_parser("type")
    q.add_argument("text")

    q = sub.add_parser("key")
    q.add_argument("code")

    q = sub.add_parser("swipe")
    q.add_argument("x1"); q.add_argument("y1"); q.add_argument("x2"); q.add_argument("y2")
    q.add_argument("ms", nargs="?", default="300")

    q = sub.add_parser("long")
    q.add_argument("x"); q.add_argument("y")
    q.add_argument("ms", nargs="?", default="800")

    q = sub.add_parser("shot")
    q.add_argument("out")

    q = sub.add_parser("shell")
    q.add_argument("rest", nargs=argparse.REMAINDER)

    args = p.parse_args()
    SERIAL = pick_serial(args.serial)
    if not SERIAL:
        print("no adb device")
        sys.exit(1)

    if args.cmd == "install":
        apk = r"app\build\outputs\apk\release\app-release.apk"
        if not os.path.isfile(apk):
            apk = r"app\build\outputs\apk\debug\app-debug.apk"
        print("install", apk)
        print(adb("install", "-r", apk, timeout=120))
    elif args.cmd == "launch":
        adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "start", "-n", ACTIVITY)
        time.sleep(1.5)
        print("launched")
    elif args.cmd == "nodes":
        cmd_nodes(args)
    elif args.cmd == "tap":
        cmd_tap(args)
    elif args.cmd == "tapxy":
        adb("shell", "input", "tap", args.x, args.y)
        print(f"tapped {args.x},{args.y}")
    elif args.cmd == "wait":
        cmd_wait(args)
    elif args.cmd == "type":
        adb("shell", "input", "text", args.text.replace(" ", "%s"))
        print("typed")
    elif args.cmd == "key":
        adb("shell", "input", "keyevent", args.code)
        print("key", args.code)
    elif args.cmd == "back":
        adb("shell", "input", "keyevent", "4")
        print("back")
    elif args.cmd == "swipe":
        adb("shell", "input", "swipe", args.x1, args.y1, args.x2, args.y2, args.ms)
        print("swiped")
    elif args.cmd == "long":
        adb("shell", "input", "swipe", args.x, args.y, args.x, args.y, args.ms)
        print("long", args.x, args.y)
    elif args.cmd == "shot":
        data = adb("exec-out", "screencap", "-p", binary=True)
        with open(args.out, "wb") as f:
            f.write(data)
        print("saved", args.out, len(data))
    elif args.cmd == "shell":
        print(adb("shell", *args.rest))


if __name__ == "__main__":
    main()
