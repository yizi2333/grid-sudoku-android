"""Generate and verify the original, deterministic offline puzzle catalog."""

import argparse
import itertools
import random
from collections import Counter, defaultdict
from functools import lru_cache
from pathlib import Path


OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/puzzles.txt"
SEED = 511411
COUNTS = {"C": 100, "R": 30, "S": 60, "K": 60, "D": 366}


def box_shape(size):
    return (2, 3) if size == 6 else (3, 3)


def box(size, row, col):
    height, width = box_shape(size)
    return row // height * (size // width) + col // width


@lru_cache(maxsize=None)
def locations(size):
    return tuple((i // size, i % size, box(size, i // size, i % size))
                 for i in range(size * size))


@lru_cache(maxsize=None)
def sum_masks(size, length, total):
    return tuple(sum(1 << (n - 1) for n in nums)
                 for nums in itertools.combinations(range(1, size + 1), length)
                 if sum(nums) == total)


def count_solutions(givens, size, cages=()):
    """Count up to two solutions using MRV and row, column, box and cage masks."""
    full = (1 << size) - 1
    rows, cols, boxes = ([0] * size for _ in range(3))
    cell_cage = [-1] * len(givens)
    cage_masks = []
    used = [0] * len(cages)
    for index, (total, cells) in enumerate(cages):
        cage_masks.append(sum_masks(size, len(cells), total))
        for cell in cells:
            cell_cage[cell] = index
    empty = []
    positions = locations(size)
    for i, value in enumerate(givens):
        if not value:
            empty.append(i)
            continue
        bit = 1 << (value - 1)
        r, c, b = positions[i]
        cage = cell_cage[i]
        if rows[r] & bit or cols[c] & bit or boxes[b] & bit:
            return 0
        if cage >= 0 and used[cage] & bit:
            return 0
        rows[r] |= bit
        cols[c] |= bit
        boxes[b] |= bit
        if cage >= 0:
            used[cage] |= bit

    @lru_cache(maxsize=None)
    def cage_options(cage, taken):
        options = 0
        for allowed in cage_masks[cage]:
            if allowed & taken == taken:
                options |= allowed ^ taken
        return options

    for cage, taken in enumerate(used):
        if not any(mask & taken == taken for mask in cage_masks[cage]):
            return 0

    def search(start):
        if start == len(empty):
            return 1
        best, best_bits, best_count = start, 0, size + 1
        for position in range(start, len(empty)):
            i = empty[position]
            r, c, b = positions[i]
            bits = full & ~(rows[r] | cols[c] | boxes[b])
            cage = cell_cage[i]
            if cage >= 0:
                bits &= cage_options(cage, used[cage])
            count = bits.bit_count()
            if count < best_count:
                best, best_bits, best_count = position, bits, count
                if count <= 1:
                    break
        if not best_bits:
            return 0
        empty[start], empty[best] = empty[best], empty[start]
        i = empty[start]
        r, c, b = positions[i]
        cage = cell_cage[i]
        total = 0
        while best_bits and total < 2:
            bit = best_bits & -best_bits
            best_bits ^= bit
            rows[r] |= bit
            cols[c] |= bit
            boxes[b] |= bit
            if cage >= 0:
                used[cage] |= bit
            total += search(start + 1)
            rows[r] ^= bit
            cols[c] ^= bit
            boxes[b] ^= bit
            if cage >= 0:
                used[cage] ^= bit
        empty[start], empty[best] = empty[best], empty[start]
        return min(2, total)

    return search(0)


def solved_grid(rng, size):
    height, width = box_shape(size)
    rows, cols, boxes = ([set() for _ in range(size)] for _ in range(3))
    cells = [0] * (size * size)
    positions = locations(size)

    def fill(start):
        if start == len(cells):
            return True
        r, c, b = positions[start]
        options = sorted(set(range(1, size + 1)) - rows[r] - cols[c] - boxes[b])
        rng.shuffle(options)
        for digit in options:
            cells[start] = digit
            rows[r].add(digit)
            cols[c].add(digit)
            boxes[b].add(digit)
            if fill(start + 1):
                return True
            boxes[b].remove(digit)
            cols[c].remove(digit)
            rows[r].remove(digit)
        return False

    if not fill(0) or height * width != size:
        raise RuntimeError("Could not produce a solved grid")
    return cells


def transformed(index, size, symmetry):
    row, col = divmod(index, size)
    if symmetry == 0:
        return size * size - 1 - index
    if symmetry == 1:
        return row * size + size - 1 - col
    return col * size + row


def neighbors(index, size):
    row, col = divmod(index, size)
    for r, c in ((row - 1, col), (row + 1, col), (row, col - 1), (row, col + 1)):
        if 0 <= r < size and 0 <= c < size:
            yield r * size + c


def make_cages(rng, solution):
    remaining = set(range(81))
    cages = []
    while remaining:
        first = rng.choice(sorted(remaining))
        cells = [first]
        remaining.remove(first)
        target = rng.choice((2, 2, 3, 3, 4))
        digits = {solution[first]}
        while len(cells) < target:
            adjacent = {n for cell in cells for n in neighbors(cell, 9)
                        if n in remaining and solution[n] not in digits}
            if not adjacent:
                break
            next_cell = rng.choice(sorted(adjacent))
            remaining.remove(next_cell)
            digits.add(solution[next_cell])
            cells.append(next_cell)
        cages.append((sum(digits), tuple(sorted(cells))))
    return tuple(sorted(cages, key=lambda cage: cage[1][0]))


def make_puzzle(rng, mode, level):
    size = 6 if mode == "R" else 9
    target_ranges = ((40, 44), (35, 39), (31, 34), (27, 30), (23, 26))
    if mode == "K":
        target_ranges = ((13, 15), (7, 9), (0, 2))
    if mode == "R":
        target_ranges = ((16, 20),)
    for _ in range(100):
        solution = solved_grid(rng, size)
        cages = make_cages(rng, solution) if mode == "K" else ()
        low, high = target_ranges[level] if mode != "S" else (30, 35)
        target = rng.randint(low, high)
        cells = solution.copy()
        active = len(cells)
        order = list(range(len(cells)))
        if cages:
            singles = {cage[1][0] for cage in cages if len(cage[1]) == 1}
            order = [cell for cell in order if cell not in singles]
            for cell in singles:
                cells[cell] = 0
            active -= len(singles)
        rng.shuffle(order)
        for index in order:
            if not cells[index]:
                continue
            mirrored = transformed(index, size, level) if mode == "S" else index
            group = (index,) if mirrored == index else (index, mirrored)
            if active - len(group) < target:
                continue
            for cell in group:
                cells[cell] = 0
            if count_solutions(cells, size, cages) == 1:
                active -= len(group)
                if active == target:
                    break
            else:
                for cell in group:
                    cells[cell] = solution[cell]
        if active <= high:
            return size, cells, solution, cages
    raise RuntimeError(f"Could not generate {mode} level {level}")


def encode_grid(values):
    return "".join(map(str, values))


def generate():
    rng = random.Random(SEED)
    seen = set()
    groups = (("C", 5, 20), ("R", 1, 30), ("S", 3, 20), ("K", 3, 20), ("D", 1, 366))
    for mode, levels, count in groups:
        for level in range(levels):
            for index in range(count):
                difficulty = 1 + index % 3 if mode == "D" else level
                while True:
                    size, givens, solution, cages = make_puzzle(rng, mode, difficulty)
                    key = (encode_grid(givens), cages)
                    if key not in seen:
                        seen.add(key)
                        break
                cage_text = ";".join(f"{total}:" + ",".join(map(str, cells))
                                     for total, cells in cages)
                yield "|".join((f"{mode}{level}-{index:03}", mode, str(difficulty),
                                str(size), encode_grid(givens), encode_grid(solution), cage_text))
        print(f"Generated {mode}: {levels * count}", flush=True)


def verify(lines):
    counts = Counter()
    levels = Counter()
    identifiers = set()
    givens_seen = set()
    for line in lines:
        key, mode, level, size, givens, solution, encoded = line.strip().split("|")
        level, size = int(level), int(size)
        givens, solution = list(map(int, givens)), list(map(int, solution))
        cages = []
        for cage in encoded.split(";") if encoded else ():
            total, cells = cage.split(":")
            cages.append((int(total), tuple(map(int, cells.split(",")))))
        grid_key = (tuple(givens), tuple(cages))
        assert key not in identifiers and grid_key not in givens_seen, key
        identifiers.add(key)
        givens_seen.add(grid_key)
        assert size == (6 if mode == "R" else 9), key
        assert len(givens) == len(solution) == size * size, key
        assert all(1 <= s <= size and g in (0, s) for g, s in zip(givens, solution)), key
        if mode == "S":
            assert all(bool(g) == bool(givens[transformed(i, size, level)])
                       for i, g in enumerate(givens)), key
        if mode == "K":
            assert sorted(itertools.chain.from_iterable(cells for _, cells in cages)) == list(range(81)), key
            for total, cells in cages:
                digits = {solution[i] for i in cells}
                assert len(digits) == len(cells) and sum(digits) == total, key
                reached = {cells[0]}
                frontier = list(reached)
                while frontier:
                    for neighbor in neighbors(frontier.pop(), size):
                        if neighbor in cells and neighbor not in reached:
                            reached.add(neighbor)
                            frontier.append(neighbor)
                assert reached == set(cells), key
        else:
            assert not cages, key
        assert count_solutions(solution, size, cages) == 1, key
        assert count_solutions(givens, size, cages) == 1, key
        counts[mode] += 1
        levels[mode, level] += 1
    assert counts == COUNTS, counts
    for mode, level_count in (("C", 5), ("S", 3), ("K", 3)):
        assert all(levels[mode, level] == 20 for level in range(level_count)), levels
    print(f"Verified {sum(counts.values())} unique-solution puzzles: {dict(counts)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true", help="only verify the existing catalog")
    args = parser.parse_args()
    if args.verify:
        verify(OUTPUT.read_text(encoding="ascii").splitlines())
    else:
        lines = list(generate())
        verify(lines)
        OUTPUT.parent.mkdir(parents=True, exist_ok=True)
        OUTPUT.write_text("\n".join(lines) + "\n", encoding="ascii", newline="\n")


if __name__ == "__main__":
    main()
