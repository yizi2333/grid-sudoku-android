"""Run the release acceptance checks on a freshly installed 方格数独 via ADB."""

import argparse
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from datetime import date, timedelta
from pathlib import Path


PACKAGE = "com.gridnote.sudoku"
ROOT = Path(__file__).resolve().parents[1]
ACCEPTANCE = ROOT / "dist" / "verification"
CELL = re.compile(r"第(\d+)行第(\d+)列，(.*)")
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


class Phone:
    def __init__(self, serial):
        self.args = ["adb"] + (["-s", serial] if serial else [])

    def call(self, *args, timeout=40):
        return subprocess.check_output(self.args + list(args), timeout=timeout)

    def launch(self):
        return self.call("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity").decode()

    def ui(self):
        problem = None
        for _ in range(3):
            raw = self.call("exec-out", "uiautomator", "dump", "/dev/tty").decode("utf-8")
            start, end = raw.find("<?xml"), raw.rfind("</hierarchy>")
            if start < 0 or end < start:
                problem = raw.strip()
                continue
            view = ET.fromstring(raw[start:end + len("</hierarchy>")])
            nodes = [node for node in view.iter("node") if node.get("package") == PACKAGE]
            if nodes:
                return nodes
            problem = "The Sudoku app is not visible"
        raise AssertionError(problem)

    def screenshot(self, name):
        ACCEPTANCE.mkdir(parents=True, exist_ok=True)
        (ACCEPTANCE / (name + ".png")).write_bytes(self.call("exec-out", "screencap", "-p"))

    def tap(self, *nodes):
        commands = []
        for node in nodes:
            left, top, right, bottom = map(int, BOUNDS.fullmatch(node.get("bounds")).groups())
            assert right > left and bottom > top, node.attrib
            commands.append(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
        self.call("shell", " && ".join(commands), timeout=100)
        time.sleep(0.28)

    def press(self, label, *, prefix=False, prop=None):
        self.tap(find(self.ui(), label, prefix=prefix, prop=prop))


def find(nodes, label, *, prefix=False, prop=None):
    keys = (prop,) if prop else ("text", "content-desc")
    for node in nodes:
        for key in keys:
            value = node.get(key, "")
            if (value.startswith(label) if prefix else value == label):
                return node
    available = [node.get("text") or node.get("content-desc") for node in nodes
                 if node.get("text") or node.get("content-desc")]
    raise AssertionError(f"Missing {label!r}. Visible: {available[:110]}")


def board(nodes, size):
    cells = {}
    for node in nodes:
        match = CELL.fullmatch(node.get("content-desc", ""))
        if match:
            row, col = int(match[1]), int(match[2])
            cells[(row - 1) * size + col - 1] = node
    assert sorted(cells) == list(range(size * size)), len(cells)
    return cells


def descriptor(cell):
    return CELL.fullmatch(cell.get("content-desc"))[3]


def match_puzzle(cells, mode):
    def digit(cell):
        match = re.match(r"题目数字 (\d+)", descriptor(cell))
        return match[1] if match else "0"

    givens = "".join(digit(cells[i]) for i in sorted(cells))
    totals = {}
    for index, cell in cells.items():
        match = re.search(r"，笼和 (\d+)$", descriptor(cell))
        if match:
            totals[index] = int(match[1])
    path = ROOT / "app/src/main/assets/puzzles.txt"
    for line in path.read_text(encoding="ascii").splitlines():
        key, category, _, _, expected, solution, cages = line.split("|")
        if category == mode and givens == expected:
            expected_totals = {}
            for cage in cages.split(";") if cages else ():
                total, addresses = cage.split(":")
                expected_totals[int(addresses.split(",")[0])] = int(total)
            if expected_totals == totals:
                return key, tuple(map(int, solution))
    raise AssertionError(f"Board did not match original {mode} catalog")


def seconds(nodes):
    for node in nodes:
        match = re.fullmatch(r"(\d{2}):(\d{2})", node.get("text", ""))
        if match:
            return 60 * int(match[1]) + int(match[2])
    raise AssertionError("Timer was not visible")


def keypad(nodes, size):
    action = "查找 " if any(n.get("content-desc") == "查找 1" for n in nodes) else "填入 "
    return [None] + [find(nodes, action + str(digit), prop="content-desc")
                     for digit in range(1, size + 1)]


def verify(phone):
    phone.launch()
    nodes = phone.ui()
    find(nodes, "开始经典")
    phone.screenshot("home")
    phone.press("开始经典")
    phone.press("入门")
    nodes = phone.ui()
    cells = board(nodes, 9)
    key, solution = match_puzzle(cells, "C")
    choices = keypad(nodes, 9)
    blank = next(i for i in cells if descriptor(cells[i]).startswith("空格"))
    wrong = solution[blank] % 9 + 1
    phone.tap(cells[blank], choices[wrong])
    nodes = phone.ui()
    find(nodes, "错误 1 / 3")
    assert "数字有误" in descriptor(board(nodes, 9)[blank])
    phone.press("撤销")
    phone.press("提示")
    nodes = phone.ui()
    apply_hint = next((node for node in nodes if re.fullmatch(r"填入 \d", node.get("text", ""))), None)
    assert apply_hint is not None, "Expected a teaching hint for the first easy puzzle"
    highlighted = next(i for i, cell in board(nodes, 9).items() if cell.get("selected") == "true")
    phone.screenshot("teaching-hint")
    phone.tap(apply_hint)
    nodes = phone.ui()
    cells = board(nodes, 9)
    assert descriptor(cells[highlighted]).split("，")[0] == str(solution[highlighted])
    note = next(i for i in cells if descriptor(cells[i]).startswith("空格"))
    phone.tap(cells[note], find(nodes, "笔记"), keypad(nodes, 9)[2])
    nodes = phone.ui()
    assert "笔记 2" in descriptor(board(nodes, 9)[note])
    first_time = seconds(nodes)
    phone.press("暂停")
    find(phone.ui(), "游戏已暂停")
    phone.press("离开棋盘")
    phone.call("shell", "am", "force-stop", PACKAGE)
    assert "COLD" in phone.launch(), "Expected an actual cold launch"
    phone.press("未完成经典", prefix=True)
    phone.press("结束本局并开新局")
    phone.press("进阶")
    phone.press("保留原局")
    phone.press("未完成经典", prefix=True)
    phone.press("继续游戏")
    nodes = phone.ui()
    cells = board(nodes, 9)
    assert "笔记 2" in descriptor(cells[note])
    assert descriptor(cells[highlighted]).split("，")[0] == str(solution[highlighted])
    find(nodes, "错误 1 / 3")
    assert seconds(nodes) >= first_time
    phone.press("撤销")
    assert "笔记" not in descriptor(board(phone.ui(), 9)[note])
    phone.press("返回")
    phone.press("未完成经典", prefix=True)
    phone.press("结束本局并开新局")
    phone.press("入门")
    phone.press("开新局")
    new_cells = board(phone.ui(), 9)
    new_key, _ = match_puzzle(new_cells, "C")
    assert new_key != key
    assert all(descriptor(cell).startswith(("空格", "题目数字")) for cell in new_cells.values())
    phone.press("返回")
    print(f"PASS classic {key}: restored progress, canceled replacement, and started {new_key}",
          flush=True)

    phone.press("特殊图形，", prefix=True)
    phone.press("旋转对称")
    nodes = phone.ui()
    cells = board(nodes, 9)
    key, _ = match_puzzle(cells, "S")
    pattern = [descriptor(cells[i]).startswith("题目数字") for i in sorted(cells)]
    assert pattern == pattern[::-1]
    phone.press("返回")
    print(f"PASS symmetric shape {key}", flush=True)

    phone.press("杀手数独，", prefix=True)
    phone.press("挑战")
    nodes = phone.ui()
    cells = board(nodes, 9)
    key, _ = match_puzzle(cells, "K")
    assert sum("笼和" in descriptor(cell) for cell in cells.values()) >= 20
    phone.screenshot("killer")
    phone.press("提示")
    assert any("笼内数字互异" in node.get("text", "") for node in phone.ui())
    phone.press("返回")
    print(f"PASS killer {key}: cages visible, cage explanation", flush=True)

    phone.press("每日")
    today = date.fromisoformat(phone.call("shell", "date", "+%F").decode().strip())
    nodes = phone.ui()
    find(nodes, str(today), prefix=True, prop="content-desc")
    phone.press("开始挑战")
    first, _ = match_puzzle(board(phone.ui(), 9), "D")
    phone.press("返回")
    yesterday = today - timedelta(days=1)
    if yesterday.month != today.month:
        phone.press("上个月")
    phone.press(str(yesterday), prefix=True, prop="content-desc")
    phone.press("开始挑战")
    second, _ = match_puzzle(board(phone.ui(), 9), "D")
    assert first != second
    phone.press("返回")
    phone.press("开始")
    print(f"PASS daily dates: {today} {first}; {yesterday} {second}", flush=True)

    phone.press("休闲模式，", prefix=True)
    nodes = phone.ui()
    cells = board(nodes, 6)
    key, solution = match_puzzle(cells, "R")
    keys = keypad(nodes, 6)
    moves = []
    for i in sorted(cells):
        if descriptor(cells[i]).startswith("空格"):
            moves.extend((cells[i], keys[solution[i]]))
    phone.tap(*moves)
    find(phone.ui(), "解题成功")
    phone.press("返回", prop="text")
    phone.press("统计")
    nodes = phone.ui()
    find(nodes, "完赛局数")
    find(nodes, "1")
    find(nodes, "100%")
    phone.screenshot("statistics")
    phone.call("shell", "am", "force-stop", PACKAGE)
    phone.launch()
    phone.press("统计")
    find(phone.ui(), "1")
    phone.press("开始")
    print(f"PASS casual {key}: completed 6×6 board, exactly one persistent win", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="ADB device serial if multiple devices are connected")
    args = parser.parse_args()
    verify(Phone(args.serial))


if __name__ == "__main__":
    main()
