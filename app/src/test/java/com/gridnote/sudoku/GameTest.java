package com.gridnote.sudoku;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;

public final class GameTest {
    private static Catalog catalog;

    @BeforeClass
    public static void loadPuzzles() throws IOException {
        Path path = Path.of("src/main/assets/puzzles.txt");
        if (!Files.exists(path)) path = Path.of("app").resolve(path);
        catalog = new Catalog(Files.newBufferedReader(path, StandardCharsets.US_ASCII));
    }

    @Test
    public void mistakesSurviveUndoAndThreeEndsTheGame() {
        Game game = game(Puzzle.Mode.CLASSIC, 0);
        game.selected = blank(game, -1);
        int wrong = game.puzzle.solution[game.selected] % game.puzzle.size + 1;
        assertFalse(game.enter(0, true, true, true));
        assertTrue(game.enter(wrong, true, true, true));
        assertFalse(game.enter(wrong, true, true, true));
        assertEquals(1, game.mistakes);
        assertTrue(game.undo());
        assertEquals(0, game.values[game.selected]);
        assertTrue(game.enter(wrong, true, true, true));
        assertTrue(game.erase());
        assertTrue(game.enter(wrong, true, true, true));
        assertEquals(Game.FAILED, game.status);
        assertFalse(game.undo());
        assertFalse(game.erase());
    }

    @Test
    public void notesTogglePruneAndUndoTogether() {
        Game game = game(Puzzle.Mode.CASUAL, 0);
        int cell = blank(game, -1);
        int peer = -1;
        for (int i = 0; i < game.values.length; i++) {
            if (game.values[i] == 0 && i != cell && game.puzzle.peers(i, cell)) {
                peer = i;
                break;
            }
        }
        assertTrue(peer >= 0);
        int digit = game.puzzle.solution[cell];
        game.selected = peer;
        game.noteMode = true;
        assertTrue(game.enter(digit, true, true, true));
        assertEquals(Game.bit(digit), game.notes[peer]);
        assertEquals(0, game.values[peer]);
        game.selected = cell;
        game.noteMode = false;
        assertTrue(game.enter(digit, true, true, true));
        assertEquals(0, game.notes[peer]);
        assertTrue(game.undo());
        assertEquals(Game.bit(digit), game.notes[peer]);
        assertEquals(0, game.values[cell]);
    }

    @Test
    public void hiddenFeedbackPausesEvenAnEnabledErrorLimit() {
        Game game = game(Puzzle.Mode.CLASSIC, 4);
        int cell = blank(game, -1);
        game.selected = cell;
        int wrong = game.puzzle.solution[cell] % 9 + 1;
        for (int i = 0; i < 4; i++) {
            assertTrue(game.enter(wrong, false, true, false));
            assertTrue(game.erase());
        }
        assertEquals(0, game.mistakes);
        assertEquals(Game.PLAYING, game.status);
    }

    @Test
    public void confirmedNumberCannotBeOverwrittenOrErasedButCanBeUndone() {
        Game game = game(Puzzle.Mode.CLASSIC, 0);
        int cell = blank(game, -1);
        int answer = game.puzzle.solution[cell];
        int wrong = answer % 9 + 1;
        game.selected = cell;
        assertTrue(game.enter(answer, true, false, true));
        assertTrue(game.confirmed.get(cell));
        assertFalse(game.enter(wrong, true, true, true));
        assertFalse(game.enter(wrong, false, true, true));
        assertFalse(game.erase());
        assertEquals(answer, game.values[cell]);
        assertEquals(0, game.mistakes);
        assertEquals(1, game.history.size());
        assertTrue(game.undo());
        assertTrue(game.editable(cell));
        assertEquals(0, game.values[cell]);
    }

    @Test
    public void hiddenNumbersStayEditableUntilFeedbackConfirmsThem() {
        Game game = game(Puzzle.Mode.CLASSIC, 0);
        int cell = blank(game, -1);
        int answer = game.puzzle.solution[cell];
        int wrong = answer % 9 + 1;
        game.selected = cell;
        assertTrue(game.enter(answer, false, true, true));
        assertTrue(game.editable(cell));
        assertTrue(game.enter(wrong, false, true, true));
        assertFalse(game.confirmVisibleAnswers());
        assertTrue(game.undo());
        assertEquals(answer, game.values[cell]);
        assertTrue(game.confirmVisibleAnswers());
        assertFalse(game.editable(cell));
        assertEquals(0, game.mistakes);
    }

    @Test
    public void digitLookupFollowsDisplayedNumbersAndWrapsFromAFixedCell() {
        Game game = game(Puzzle.Mode.CLASSIC, 0);
        int cell = blank(game, -1);
        int digit = game.puzzle.solution[cell];
        game.selected = cell;
        assertEquals(-1, game.nextMatchingCell(digit));
        assertTrue(game.enter(digit, true, true, true));
        int[] matches = IntStream.range(0, game.values.length)
                .filter(i -> game.values[i] == digit).toArray();
        int next = IntStream.range(0, matches.length).filter(i -> matches[i] == cell)
                .findFirst().orElseThrow();
        assertTrue(matches.length > 1);
        assertEquals(matches[(next + 1) % matches.length], game.nextMatchingCell(digit));
        game.selected = matches[matches.length - 1];
        assertEquals(matches[0], game.nextMatchingCell(digit));
        assertEquals(-1, game.nextMatchingCell(0));
        assertEquals(1, game.history.size());
        assertEquals(0, game.mistakes);
    }

    @Test
    public void digitLookupIncludesVisibleUnconfirmedEntriesButSkipsNotes() {
        Game game = game(Puzzle.Mode.CLASSIC, 0);
        int given = IntStream.range(0, game.values.length)
                .filter(i -> game.puzzle.givens[i] != 0).findFirst().orElseThrow();
        int digit = game.values[given];
        int note = blank(game, given);
        int filled = blank(game, note);
        game.selected = note;
        game.noteMode = true;
        assertTrue(game.enter(digit, false, false, false));
        game.selected = filled;
        game.noteMode = false;
        assertTrue(game.enter(digit, false, false, false));
        game.selected = given;
        assertEquals(filled, game.nextMatchingCell(digit));
    }

    @Test
    public void completedGamesCannotBeSettledAgain() {
        Game game = game(Puzzle.Mode.CASUAL, 0);
        for (int i = 0; i < game.values.length; i++) {
            if (game.values[i] == 0) assertTrue(game.reveal(i, true));
        }
        assertEquals(Game.WON, game.status);
        assertArrayEquals(game.puzzle.solution, game.values);
        int hints = game.hints;
        assertTrue(hints > 0);
        assertFalse(game.reveal(blank(new Game(game.puzzle, ""), -1), true));
        assertFalse(game.undo());
        assertEquals(hints, game.hints);
    }

    @Test
    public void hintsAreSoundAcrossAllBundledModes() {
        Set<Rules.Kind> used = new HashSet<>();
        for (Puzzle.Mode mode : Puzzle.Mode.values()) {
            for (int level = 0; level < mode.levels.size(); level++) {
                for (Puzzle puzzle : catalog.choices(mode, level)) {
                    Game game = new Game(puzzle, "");
                    Rules.Hint hint = Rules.hint(game);
                    assertNotNull(puzzle.id, hint);
                    assertEquals(puzzle.id, 0, game.values[hint.cell]);
                    assertEquals(puzzle.id, puzzle.solution[hint.cell], hint.digit);
                    assertFalse(hint.explanation.isEmpty());
                    assertTrue(hint.related.length > 0);
                    used.add(hint.kind);
                }
            }
        }
        assertTrue(used.contains(Rules.Kind.SINGLE));
        assertTrue(used.contains(Rules.Kind.CAGE));
        Game game = game(Puzzle.Mode.KILLER, 2);
        game.selected = blank(game, -1);
        game.enter(game.puzzle.solution[game.selected] % 9 + 1, true, true, true);
        assertEquals(Rules.Kind.REPAIR, Rules.hint(game).kind);
    }

    @Test
    public void dailyDateIsDeterministicAndChangesAtMidnight() {
        LocalDate day = LocalDate.of(2026, 11, 24);
        assertEquals(catalog.daily(day).id, catalog.daily(LocalDate.parse(day.toString())).id);
        assertNotEquals(catalog.daily(day).id, catalog.daily(day.plusDays(1)).id);
        assertEquals(catalog.daily(day).id, catalog.daily(day.plusDays(366)).id);
    }

    private Game game(Puzzle.Mode mode, int level) {
        return new Game(catalog.choices(mode, level).get(0), "");
    }

    private int blank(Game game, int after) {
        for (int i = after + 1; i < game.values.length; i++) {
            if (game.values[i] == 0) return i;
        }
        throw new AssertionError("Expected an empty cell");
    }
}
