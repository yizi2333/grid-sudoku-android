package com.gridnote.sudoku;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Catalog {
    private static final LocalDate DAILY_START = LocalDate.of(2026, 1, 1);
    private final Map<String, Puzzle> byId = new HashMap<>();
    private final Map<Puzzle.Mode, List<Puzzle>> byMode = new EnumMap<>(Puzzle.Mode.class);

    Catalog(Reader reader) throws IOException {
        for (Puzzle.Mode mode : Puzzle.Mode.values()) byMode.put(mode, new ArrayList<>());
        try (BufferedReader lines = new BufferedReader(reader)) {
            String line;
            while ((line = lines.readLine()) != null) {
                String[] fields = line.split("\\|", -1);
                List<Puzzle.Cage> cages = new ArrayList<>();
                if (!fields[6].isEmpty()) {
                    for (String part : fields[6].split(";")) {
                        String[] cage = part.split(":");
                        String[] indices = cage[1].split(",");
                        int[] cells = new int[indices.length];
                        for (int i = 0; i < cells.length; i++) cells[i] = Integer.parseInt(indices[i]);
                        cages.add(new Puzzle.Cage(Integer.parseInt(cage[0]), cells));
                    }
                }
                Puzzle puzzle = new Puzzle(fields[0], Puzzle.Mode.forCode(fields[1]),
                        Integer.parseInt(fields[2]), Integer.parseInt(fields[3]),
                        digits(fields[4]), digits(fields[5]), cages);
                byMode.get(puzzle.mode).add(puzzle);
                byId.put(puzzle.id, puzzle);
            }
        }
    }

    private int[] digits(String text) {
        int[] result = new int[text.length()];
        for (int i = 0; i < text.length(); i++) result[i] = text.charAt(i) - '0';
        return result;
    }

    Puzzle get(String id) {
        return byId.get(id);
    }

    List<Puzzle> choices(Puzzle.Mode mode, int level) {
        List<Puzzle> candidates = new ArrayList<>();
        for (Puzzle puzzle : byMode.get(mode)) {
            if (puzzle.level == level) candidates.add(puzzle);
        }
        return candidates;
    }

    Puzzle daily(LocalDate date) {
        List<Puzzle> daily = byMode.get(Puzzle.Mode.DAILY);
        int offset = (int) Math.floorMod(date.toEpochDay() - DAILY_START.toEpochDay(), (long) daily.size());
        return daily.get(offset);
    }

    static LocalDate dailyStart() {
        return DAILY_START;
    }
}
