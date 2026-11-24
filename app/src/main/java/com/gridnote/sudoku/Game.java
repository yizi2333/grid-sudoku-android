package com.gridnote.sudoku;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.UUID;

final class Game {
    static final int PLAYING = 0, WON = 1, FAILED = 2, ABANDONED = 3;
    static final int ERROR_LIMIT = 3;
    private static final int HISTORY_LIMIT = 100;

    static final class Snapshot {
        final int[] values, notes;
        final BitSet confirmed;
        final int selected;

        Snapshot(int[] values, int[] notes, BitSet confirmed, int selected) {
            this.values = values.clone();
            this.notes = notes.clone();
            this.confirmed = (BitSet) confirmed.clone();
            this.selected = selected;
        }
    }

    final String id;
    final Puzzle puzzle;
    final String date;
    final long started;
    final Deque<Snapshot> history = new ArrayDeque<>();
    int[] values, notes;
    BitSet confirmed = new BitSet();
    int selected = -1, mistakes, hints, status;
    long millis;
    boolean noteMode;

    Game(Puzzle puzzle, String date) {
        this(UUID.randomUUID().toString(), puzzle, date, System.currentTimeMillis());
    }

    Game(String id, Puzzle puzzle, String date, long started) {
        this.id = id;
        this.puzzle = puzzle;
        this.date = date;
        this.started = started;
        values = puzzle.givens.clone();
        notes = new int[values.length];
    }

    static int bit(int digit) {
        return 1 << (digit - 1);
    }

    boolean editable(int cell) {
        return status == PLAYING && cell >= 0 && cell < values.length
                && !fixed(cell);
    }

    boolean fixed(int cell) {
        return cell >= 0 && cell < values.length
                && (puzzle.givens[cell] != 0 || confirmed.get(cell));
    }

    int nextMatchingCell(int digit) {
        if (status != PLAYING || !fixed(selected) || digit < 1 || digit > puzzle.size) return -1;
        for (int offset = 1; offset < values.length; offset++) {
            int cell = (selected + offset) % values.length;
            if (values[cell] == digit) return cell;
        }
        return -1;
    }

    boolean enter(int digit, boolean feedback, boolean check, boolean pruneNotes) {
        if (!editable(selected) || digit < 1 || digit > puzzle.size) return false;
        if (noteMode) {
            if (values[selected] != 0) return false;
            checkpoint();
            notes[selected] ^= bit(digit);
            return true;
        }
        return place(selected, digit, feedback, check, pruneNotes);
    }

    boolean reveal(int cell, boolean pruneNotes) {
        if (!editable(cell) || !place(cell, puzzle.solution[cell], true, false, pruneNotes)) return false;
        hints++;
        return true;
    }

    private boolean place(int cell, int digit, boolean feedback, boolean check, boolean pruneNotes) {
        if (!editable(cell) || values[cell] == digit) return false;
        checkpoint();
        selected = cell;
        values[cell] = digit;
        notes[cell] = 0;
        boolean correct = isCorrect(cell);
        if (feedback && correct) confirmed.set(cell);
        if (pruneNotes && (!feedback || correct)) {
            int mask = ~bit(digit);
            for (int i = 0; i < notes.length; i++) {
                if (i != cell && puzzle.peers(i, cell)) notes[i] &= mask;
            }
        }
        if (feedback && !correct && check && ++mistakes >= ERROR_LIMIT) status = FAILED;
        if (Arrays.equals(values, puzzle.solution)) status = WON;
        return true;
    }

    boolean isCorrect(int cell) {
        return values[cell] == puzzle.solution[cell];
    }

    boolean confirmVisibleAnswers() {
        int before = confirmed.cardinality();
        for (int cell = 0; cell < values.length; cell++) {
            if (puzzle.givens[cell] == 0 && isCorrect(cell)) confirmed.set(cell);
        }
        return confirmed.cardinality() != before;
    }

    boolean erase() {
        if (!editable(selected) || values[selected] == 0 && notes[selected] == 0) return false;
        checkpoint();
        values[selected] = 0;
        notes[selected] = 0;
        return true;
    }

    private void checkpoint() {
        if (history.size() == HISTORY_LIMIT) history.removeFirst();
        history.addLast(new Snapshot(values, notes, confirmed, selected));
    }

    boolean undo() {
        if (status != PLAYING || history.isEmpty()) return false;
        Snapshot snapshot = history.removeLast();
        values = snapshot.values;
        notes = snapshot.notes;
        confirmed = snapshot.confirmed;
        selected = snapshot.selected;
        return true;
    }

    int remaining(int digit, boolean feedback) {
        int count = puzzle.size;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == digit && (!feedback || isCorrect(i))) count--;
        }
        return Math.max(0, count);
    }

}
