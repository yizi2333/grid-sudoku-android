package com.gridnote.sudoku;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;

import java.util.function.IntConsumer;

@SuppressLint("ViewConstructor") // A board is constructed with a live Game rather than inflated.
final class BoardView extends ViewGroup {
    private final Palette palette;
    private final Game game;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface digits = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface givenDigits = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final DashPathEffect dashes;
    private final boolean[] related;
    private final int[] totals;
    private int hintCell = -1;
    private boolean feedback;

    BoardView(Context context, Palette palette, Game game, IntConsumer onCellTap) {
        super(context);
        this.palette = palette;
        this.game = game;
        int count = game.values.length;
        dashes = new DashPathEffect(new float[] {palette.dp(2), palette.dp(2)}, 0);
        related = new boolean[count];
        totals = new int[count];
        for (Puzzle.Cage cage : game.puzzle.cages) totals[cage.cells[0]] = cage.total;
        for (int i = 0; i < count; i++) {
            final int cell = i;
            View tile = new Cell(context, cell);
            tile.setFocusable(true);
            tile.setSoundEffectsEnabled(false);
            if (game.status == Game.PLAYING) tile.setOnClickListener(v -> onCellTap.accept(cell));
            addView(tile, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
    }

    void showState(boolean feedback, Rules.Hint hint) {
        this.feedback = feedback;
        java.util.Arrays.fill(related, false);
        hintCell = hint == null ? -1 : hint.cell;
        if (hint != null) {
            for (int cell : hint.related) related[cell] = true;
        }
        for (int i = 0; i < getChildCount(); i++) {
            View tile = getChildAt(i);
            tile.setSelected(i == game.selected);
            tile.setContentDescription(description(i));
            tile.invalidate();
        }
        invalidate();
    }

    private String description(int cell) {
        int n = game.puzzle.size;
        StringBuilder details = new StringBuilder("第").append(cell / n + 1)
                .append("行第").append(cell % n + 1).append("列，");
        if (game.puzzle.givens[cell] != 0) details.append("题目数字 ");
        if (game.values[cell] != 0) {
            details.append(game.values[cell]);
            if (wrong(cell)) details.append("，数字有误");
            else if (feedback && game.confirmed.get(cell)) details.append("，已确认正确");
        } else {
            details.append("空格");
            if (game.notes[cell] != 0) {
                details.append("，笔记");
                for (int digit = 1; digit <= n; digit++) {
                    if ((game.notes[cell] & Game.bit(digit)) != 0) details.append(' ').append(digit);
                }
            }
        }
        if (totals[cell] > 0) details.append("，笼和 ").append(totals[cell]);
        return details.toString();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int hint = MeasureSpec.getMode(heightSpec);
        int edge = hint == MeasureSpec.EXACTLY || hint == MeasureSpec.AT_MOST
                ? Math.min(width, MeasureSpec.getSize(heightSpec)) : width;
        setMeasuredDimension(edge, edge);
        int n = game.puzzle.size;
        for (int i = 0; i < getChildCount(); i++) {
            int x = i % n;
            int y = i / n;
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(bound(x + 1, edge) - bound(x, edge),
                    MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bound(y + 1, edge) - bound(y, edge),
                    MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int n = game.puzzle.size;
        int edge = getWidth();
        for (int i = 0; i < getChildCount(); i++) {
            int x = i % n;
            int y = i / n;
            getChildAt(i).layout(bound(x, edge), bound(y, edge), bound(x + 1, edge), bound(y + 1, edge));
        }
    }

    private int bound(int index, int edge) {
        return Math.round(index * (float) edge / game.puzzle.size);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int edge = getWidth();
        Puzzle puzzle = game.puzzle;
        for (int i = 1; i < puzzle.size; i++) {
            float at = bound(i, edge);
            drawLine(canvas, at, 0, at, edge, i % puzzle.boxWidth == 0);
            drawLine(canvas, 0, at, edge, at, i % puzzle.boxHeight == 0);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(palette.dp(2));
        paint.setColor(palette.boldLine);
        float inset = paint.getStrokeWidth() * 0.5f;
        canvas.drawRoundRect(inset, inset, edge - inset, edge - inset,
                palette.dp(6), palette.dp(6), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLine(Canvas canvas, float x, float y, float endX, float endY, boolean strong) {
        paint.setStrokeWidth(palette.dp(strong ? 2 : 1));
        paint.setColor(strong ? palette.boldLine : palette.line);
        canvas.drawLine(x, y, endX, endY, paint);
    }

    private boolean wrong(int cell) {
        return feedback && game.puzzle.givens[cell] == 0 && game.values[cell] != 0
                && !game.isCorrect(cell);
    }

    private int cellColor(int cell, boolean wrong) {
        int selected = game.selected;
        if (cell == hintCell) return palette.softGold;
        if (cell == selected) return wrong ? palette.softError : palette.selected;
        if (wrong) return palette.softError;
        if (related[cell]) return palette.softGold;
        if (selected < 0) return palette.paper;
        if (game.values[cell] != 0 && game.values[cell] == game.values[selected]) return palette.same;
        return game.puzzle.peers(cell, selected) ? palette.ambient : palette.paper;
    }

    private final class Cell extends View {
        final int cell;

        Cell(Context context, int cell) {
            super(context);
            this.cell = cell;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean wrong = wrong(cell);
            canvas.drawColor(cellColor(cell, wrong));
            float w = getWidth();
            float h = getHeight();
            if (game.puzzle.cellCage[cell] >= 0) drawCage(canvas, w, h);
            int value = game.values[cell];
            paint.setTextAlign(Paint.Align.CENTER);
            if (value != 0) {
                paint.setColor(wrong ? palette.error
                        : game.puzzle.givens[cell] != 0 ? palette.ink : palette.moss);
                paint.setTypeface(game.puzzle.givens[cell] == 0 ? digits : givenDigits);
                paint.setTextSize(h * (game.puzzle.size == 6 ? 0.53f : 0.56f));
                float mid = totals[cell] > 0 ? h * 0.59f : h * 0.53f;
                canvas.drawText(Integer.toString(value), w / 2, mid - (paint.ascent() + paint.descent()) / 2, paint);
                if (feedback && game.confirmed.get(cell)) drawConfirmation(canvas, w, h);
            } else if (game.notes[cell] != 0) {
                paint.setColor(palette.muted);
                paint.setTypeface(digits);
                paint.setTextSize(h * 0.22f);
                for (int digit = 1; digit <= game.puzzle.size; digit++) {
                    if ((game.notes[cell] & Game.bit(digit)) == 0) continue;
                    float x = w * ((digit - 1) % 3 + 0.5f) / 3;
                    float y = h * ((digit - 1) / 3 + 0.54f) / 3;
                    if (totals[cell] > 0) y = y * 0.82f + h * 0.16f;
                    canvas.drawText(Integer.toString(digit), x, y - (paint.ascent() + paint.descent()) / 2, paint);
                }
            }
            if (totals[cell] > 0) {
                paint.setTextAlign(Paint.Align.LEFT);
                paint.setTextSize(h * 0.22f);
                paint.setTypeface(givenDigits);
                paint.setColor(palette.gold);
                canvas.drawText(Integer.toString(totals[cell]), w * 0.15f, h * 0.30f, paint);
            }
        }

        private void drawConfirmation(Canvas canvas, float w, float h) {
            paint.setStrokeWidth(palette.dp(1.4f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(w * 0.71f, h * 0.77f, w * 0.77f, h * 0.83f, paint);
            canvas.drawLine(w * 0.77f, h * 0.83f, w * 0.87f, h * 0.71f, paint);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawCage(Canvas canvas, float w, float h) {
            Puzzle puzzle = game.puzzle;
            int n = puzzle.size;
            int[] cages = puzzle.cellCage;
            int cage = cages[cell];
            boolean left = cell % n == 0 || cages[cell - 1] != cage;
            boolean right = cell % n == n - 1 || cages[cell + 1] != cage;
            boolean top = cell < n || cages[cell - n] != cage;
            boolean bottom = cell >= n * (n - 1) || cages[cell + n] != cage;
            float pad = palette.dp(3);
            float x0 = left ? pad : 0;
            float x1 = right ? w - pad : w;
            float y0 = top ? pad : 0;
            float y1 = bottom ? h - pad : h;
            paint.setColor(palette.gold);
            paint.setStrokeWidth(palette.dp(1));
            paint.setPathEffect(dashes);
            if (left) canvas.drawLine(x0, y0, x0, y1, paint);
            if (right) canvas.drawLine(x1, y0, x1, y1, paint);
            if (top) canvas.drawLine(x0, y0, x1, y0, paint);
            if (bottom) canvas.drawLine(x0, y1, x1, y1, paint);
            paint.setPathEffect(null);
        }
    }
}
