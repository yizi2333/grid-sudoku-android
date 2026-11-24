package com.gridnote.sudoku;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Store extends SQLiteOpenHelper {
    static final class Stats {
        int wins, losses, dailyStreak;
        long totalWinMillis, bestMillis = Long.MAX_VALUE;
    }

    Store(Context context) {
        super(context, "grid_sudoku.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE runs (id TEXT PRIMARY KEY, puzzle TEXT NOT NULL, mode TEXT NOT NULL, "
                + "level INTEGER NOT NULL, day TEXT NOT NULL, started INTEGER NOT NULL, "
                + "status INTEGER NOT NULL, millis INTEGER NOT NULL, state TEXT NOT NULL)");
        db.execSQL("CREATE UNIQUE INDEX active_slot ON runs(mode, day) WHERE status = 0");
        db.execSQL("CREATE UNIQUE INDEX daily_win ON runs(day) WHERE mode = 'D' AND status = 1");
        db.execSQL("CREATE INDEX played_puzzles ON runs(mode, level, puzzle)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Missing migration from " + oldVersion + " to " + newVersion);
    }

    Game start(Puzzle puzzle, String day) {
        Game game = new Game(puzzle, day);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues abandoned = new ContentValues();
            abandoned.put("status", Game.ABANDONED);
            db.update("runs", abandoned, "mode = ? AND day = ? AND status = 0",
                    new String[] {puzzle.mode.code, day});
            ContentValues row = state(game);
            row.put("id", game.id);
            row.put("puzzle", puzzle.id);
            row.put("mode", puzzle.mode.code);
            row.put("level", puzzle.level);
            row.put("day", day);
            row.put("started", game.started);
            db.insertOrThrow("runs", null, row);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return game;
    }

    void save(Game game) {
        getWritableDatabase().update("runs", state(game), "id = ? AND status = 0",
                new String[] {game.id});
    }

    Game active(Catalog catalog, Puzzle.Mode mode, String day) {
        return load(catalog, "mode = ? AND day = ? AND status = 0", mode.code, day);
    }

    Game dailyWin(Catalog catalog, String day) {
        return load(catalog, "mode = 'D' AND day = ? AND status = 1", day);
    }

    Game byId(Catalog catalog, String id) {
        return load(catalog, "id = ?", id);
    }

    private Game load(Catalog catalog, String where, String... params) {
        try (Cursor row = getReadableDatabase().query("runs",
                new String[] {"id", "puzzle", "day", "started", "status", "millis", "state"},
                where, params, null, null, "started DESC", "1")) {
            if (!row.moveToFirst()) return null;
            Puzzle puzzle = catalog.get(row.getString(1));
            if (puzzle == null) throw new IllegalStateException("Unknown saved puzzle");
            Game game = new Game(row.getString(0), puzzle, row.getString(2), row.getLong(3));
            game.status = row.getInt(4);
            game.millis = row.getLong(5);
            decode(game, row.getString(6));
            return game;
        }
    }

    Puzzle choose(List<Puzzle> puzzles, Puzzle.Mode mode, int level) {
        Map<String, Long> lastPlayed = new HashMap<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT puzzle, MAX(started) FROM runs WHERE mode = ? AND level = ? GROUP BY puzzle",
                new String[] {mode.code, Integer.toString(level)})) {
            while (rows.moveToNext()) lastPlayed.put(rows.getString(0), rows.getLong(1));
        }
        Puzzle oldest = puzzles.get(0);
        long oldestAt = Long.MAX_VALUE;
        for (Puzzle puzzle : puzzles) {
            Long latest = lastPlayed.get(puzzle.id);
            if (latest == null) return puzzle;
            if (latest < oldestAt) {
                oldest = puzzle;
                oldestAt = latest;
            }
        }
        return oldest;
    }

    Map<LocalDate, Integer> dailyMarks(LocalDate start, LocalDate end) {
        Map<LocalDate, Integer> marks = new HashMap<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT day, status FROM runs WHERE mode = 'D' AND day BETWEEN ? AND ? AND status IN (0, 1, 2) "
                        + "ORDER BY CASE status WHEN 1 THEN 2 WHEN 0 THEN 1 ELSE 0 END",
                new String[] {start.toString(), end.toString()})) {
            while (rows.moveToNext()) marks.put(LocalDate.parse(rows.getString(0)), rows.getInt(1));
        }
        return marks;
    }

    Stats stats(Puzzle.Mode filter, LocalDate today) {
        Stats stats = new Stats();
        String modeFilter = filter == null ? "" : " AND mode = ?";
        String[] params = filter == null ? null : new String[] {filter.code};
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT status, millis FROM runs WHERE status IN (1, 2)" + modeFilter, params)) {
            while (rows.moveToNext()) {
                if (rows.getInt(0) == Game.WON) {
                    stats.wins++;
                    long millis = rows.getLong(1);
                    stats.totalWinMillis += millis;
                    stats.bestMillis = Math.min(stats.bestMillis, millis);
                } else {
                    stats.losses++;
                }
            }
        }
        Set<LocalDate> dailyWins = new HashSet<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT day FROM runs WHERE mode = 'D' AND status = 1", null)) {
            while (rows.moveToNext()) dailyWins.add(LocalDate.parse(rows.getString(0)));
        }
        LocalDate day = dailyWins.contains(today) ? today : today.minusDays(1);
        while (dailyWins.contains(day)) {
            stats.dailyStreak++;
            day = day.minusDays(1);
        }
        return stats;
    }

    private ContentValues state(Game game) {
        ContentValues row = new ContentValues();
        row.put("status", game.status);
        row.put("millis", game.millis);
        row.put("state", encode(game));
        return row;
    }

    private String encode(Game game) {
        try {
            JSONObject data = new JSONObject();
            data.put("v", array(game.values));
            data.put("n", array(game.notes));
            data.put("cell", game.selected);
            data.put("errors", game.mistakes);
            data.put("hints", game.hints);
            data.put("noteMode", game.noteMode);
            data.put("confirmed", confirmedCells(game.confirmed));
            JSONArray history = new JSONArray();
            for (Game.Snapshot item : game.history) {
                JSONArray snapshot = new JSONArray();
                snapshot.put(array(item.values));
                snapshot.put(array(item.notes));
                snapshot.put(item.selected);
                snapshot.put(confirmedCells(item.confirmed));
                history.put(snapshot);
            }
            data.put("undo", history);
            return data.toString();
        } catch (JSONException error) {
            throw new IllegalStateException("Cannot encode game", error);
        }
    }

    private JSONArray array(int[] values) {
        JSONArray data = new JSONArray();
        for (int value : values) data.put(value);
        return data;
    }

    private int[] readArray(JSONArray data) throws JSONException {
        int[] values = new int[data.length()];
        for (int i = 0; i < values.length; i++) values[i] = data.getInt(i);
        return values;
    }

    private JSONArray confirmedCells(BitSet confirmed) {
        JSONArray encoded = new JSONArray();
        for (int cell = confirmed.nextSetBit(0); cell >= 0; cell = confirmed.nextSetBit(cell + 1)) {
            encoded.put(cell);
        }
        return encoded;
    }

    private BitSet readConfirmed(JSONArray data) throws JSONException {
        BitSet confirmed = new BitSet();
        if (data != null) {
            for (int i = 0; i < data.length(); i++) confirmed.set(data.getInt(i));
        }
        return confirmed;
    }

    private void decode(Game game, String state) {
        try {
            JSONObject data = new JSONObject(state);
            game.values = readArray(data.getJSONArray("v"));
            game.notes = readArray(data.getJSONArray("n"));
            game.selected = data.getInt("cell");
            game.mistakes = data.getInt("errors");
            game.hints = data.getInt("hints");
            game.noteMode = data.getBoolean("noteMode");
            game.confirmed = readConfirmed(data.optJSONArray("confirmed"));
            JSONArray history = data.getJSONArray("undo");
            for (int i = 0; i < history.length(); i++) {
                JSONArray item = history.getJSONArray(i);
                game.history.addLast(new Game.Snapshot(readArray(item.getJSONArray(0)),
                        readArray(item.getJSONArray(1)), readConfirmed(item.optJSONArray(3)),
                        item.getInt(2)));
            }
        } catch (JSONException error) {
            throw new IllegalStateException("Cannot read saved game", error);
        }
    }
}
