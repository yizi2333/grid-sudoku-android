package com.gridnote.sudoku;

import java.util.Arrays;

final class Rules {
    enum Kind { REPAIR, SINGLE, HIDDEN, CAGE, REVEAL }

    static final class Hint {
        final int cell, digit;
        final int[] related;
        final Kind kind;
        final String explanation;

        Hint(int cell, int digit, int[] related, Kind kind, String explanation) {
            this.cell = cell;
            this.digit = digit;
            this.related = related;
            this.kind = kind;
            this.explanation = explanation;
        }
    }

    private Rules() {}

    static Hint hint(Game game) {
        Puzzle puzzle = game.puzzle;
        int[] masks = new int[game.values.length];
        int all = (1 << puzzle.size) - 1;
        for (int i = 0; i < masks.length; i++) {
            if (game.values[i] != 0 && game.values[i] != puzzle.solution[i]) {
                return new Hint(i, 0, new int[] {i}, Kind.REPAIR,
                        "第 " + coordinate(i, puzzle.size) + " 的数字有误。擦除这一格后，再继续推理。");
            }
            if (game.values[i] != 0) continue;
            int mask = all;
            for (int peer = 0; peer < masks.length; peer++) {
                if (game.values[peer] != 0 && puzzle.boardPeers(i, peer)) {
                    mask &= ~Game.bit(game.values[peer]);
                }
            }
            masks[i] = mask;
        }
        for (int i = 0; i < masks.length; i++) {
            if (Integer.bitCount(masks[i]) == 1) {
                int digit = Integer.numberOfTrailingZeros(masks[i]) + 1;
                int[] related = new int[masks.length];
                int count = 0;
                for (int j = 0; j < masks.length; j++) {
                    if (puzzle.boardPeers(i, j) && game.values[j] != 0) related[count++] = j;
                }
                return new Hint(i, digit, Arrays.copyOf(related, count), Kind.SINGLE,
                        "第 " + coordinate(i, puzzle.size) + " 的行、列和宫已排除其他数字，只剩 " + digit + "。");
            }
        }
        for (int u = 0; u < puzzle.units.length; u++) {
            int[] unit = puzzle.units[u];
            for (int digit = 1; digit <= puzzle.size; digit++) {
                int cell = -1;
                for (int member : unit) {
                    if ((masks[member] & Game.bit(digit)) == 0) continue;
                    if (cell >= 0) {
                        cell = -1;
                        break;
                    }
                    cell = member;
                }
                if (cell >= 0) {
                    String area = u < puzzle.size ? "这一行" : u < 2 * puzzle.size ? "这一列" : "这一宫";
                    return new Hint(cell, digit, unit, Kind.HIDDEN,
                            area + "只有第 " + coordinate(cell, puzzle.size) + " 可以填 " + digit + "。");
                }
            }
        }
        for (Puzzle.Cage cage : puzzle.cages) {
            int[] supported = new int[cage.cells.length];
            int[] picked = new int[cage.cells.length];
            cageAssignments(game.values, masks, cage.cells, cage.total, 0, 0, picked, supported);
            for (int i = 0; i < supported.length; i++) {
                int cell = cage.cells[i];
                if (game.values[cell] == 0 && Integer.bitCount(supported[i]) == 1) {
                    int digit = Integer.numberOfTrailingZeros(supported[i]) + 1;
                    return new Hint(cell, digit, cage.cells, Kind.CAGE,
                            "这个笼内数字互异，总和为 " + cage.total + "。结合行列宫排除后，第 "
                                    + coordinate(cell, puzzle.size) + " 只能填 " + digit + "。");
                }
            }
        }
        int target = game.selected;
        if (target < 0 || game.values[target] != 0) {
            for (int i = 0; i < masks.length; i++) {
                if (game.values[i] == 0) {
                    target = i;
                    break;
                }
            }
        }
        if (target < 0 || game.values[target] != 0) return null;
        return new Hint(target, puzzle.solution[target], new int[] {target}, Kind.REVEAL,
                "当前局面没有找到可直接讲解的一步。你可以继续推理，或揭晓高亮格的答案。");
    }

    private static void cageAssignments(int[] values, int[] masks, int[] cells, int total,
                                        int index, int used, int[] picked, int[] supported) {
        if (index == cells.length) {
            if (total == 0) {
                for (int i = 0; i < picked.length; i++) supported[i] |= picked[i];
            }
            return;
        }
        if (total <= 0) return;
        int cell = cells[index];
        int options = (values[cell] == 0 ? masks[cell] : Game.bit(values[cell])) & ~used;
        while (options != 0) {
            int bit = options & -options;
            options ^= bit;
            picked[index] = bit;
            cageAssignments(values, masks, cells, total - Integer.numberOfTrailingZeros(bit) - 1,
                    index + 1, used | bit, picked, supported);
        }
    }

    private static String coordinate(int index, int size) {
        return (index / size + 1) + " 行第 " + (index % size + 1) + " 列";
    }
}
