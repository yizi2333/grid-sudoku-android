package com.gridnote.sudoku;

import java.util.Arrays;
import java.util.List;

final class Puzzle {
    enum Mode {
        CLASSIC("C", "经典数独", "入门", "进阶", "挑战", "专家", "大师"),
        CASUAL("R", "休闲模式", "轻松"),
        SHAPE("S", "特殊图形", "旋转对称", "左右对称", "对角对称"),
        KILLER("K", "杀手数独", "入门", "进阶", "挑战"),
        DAILY("D", "每日挑战", "入门", "进阶", "挑战", "专家");

        final String code, label;
        final List<String> levels;

        Mode(String code, String label, String... levels) {
            this.code = code;
            this.label = label;
            this.levels = Arrays.asList(levels);
        }

        static Mode forCode(String code) {
            for (Mode mode : values()) {
                if (mode.code.equals(code)) return mode;
            }
            throw new IllegalArgumentException("Invalid puzzle mode " + code);
        }
    }

    static final class Cage {
        final int total;
        final int[] cells;

        Cage(int total, int[] cells) {
            this.total = total;
            this.cells = cells;
        }
    }

    final String id;
    final Mode mode;
    final int level, size, boxHeight, boxWidth;
    final int[] givens, solution, cellCage;
    final List<Cage> cages;
    final int[][] units;

    Puzzle(String id, Mode mode, int level, int size, int[] givens, int[] solution,
           List<Cage> cages) {
        this.id = id;
        this.mode = mode;
        this.level = level;
        this.size = size;
        this.givens = givens;
        this.solution = solution;
        this.cages = cages;
        boxHeight = size == 6 ? 2 : 3;
        boxWidth = 3;
        cellCage = new int[givens.length];
        Arrays.fill(cellCage, -1);
        for (int i = 0; i < cages.size(); i++) {
            for (int cell : cages.get(i).cells) cellCage[cell] = i;
        }
        units = new int[size * 3][size];
        for (int cell = 0; cell < givens.length; cell++) {
            int row = cell / size;
            int col = cell % size;
            int box = row / boxHeight * (size / boxWidth) + col / boxWidth;
            units[row][col] = cell;
            units[size + col][row] = cell;
            units[2 * size + box][row % boxHeight * boxWidth + col % boxWidth] = cell;
        }
    }

    boolean peers(int a, int b) {
        return boardPeers(a, b) || cellCage[a] >= 0 && cellCage[a] == cellCage[b];
    }

    boolean boardPeers(int a, int b) {
        return a / size == b / size || a % size == b % size
                || a / size / boxHeight == b / size / boxHeight
                && a % size / boxWidth == b % size / boxWidth;
    }
}
