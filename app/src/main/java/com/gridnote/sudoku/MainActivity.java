package com.gridnote.sudoku;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

public final class MainActivity extends Activity {
    private enum Screen { HOME, DAILY, STATS, SETTINGS, GAME }
    private enum ActionStyle { PRIMARY, SECONDARY, DANGER, QUIET }

    private enum Appearance {
        SYSTEM("跟随系统", Configuration.UI_MODE_NIGHT_UNDEFINED),
        LIGHT("浅色", Configuration.UI_MODE_NIGHT_NO),
        DARK("深色", Configuration.UI_MODE_NIGHT_YES);

        final String label;
        final int nightMode;

        Appearance(String label, int nightMode) {
            this.label = label;
            this.nightMode = nightMode;
        }

        static Appearance read(SharedPreferences preferences) {
            String saved = preferences.getString(APPEARANCE, SYSTEM.name());
            for (Appearance appearance : values()) {
                if (appearance.name().equals(saved)) return appearance;
            }
            return SYSTEM;
        }
    }

    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final Puzzle.Mode[] LOCAL_MODES = {Puzzle.Mode.CLASSIC, Puzzle.Mode.CASUAL,
            Puzzle.Mode.SHAPE, Puzzle.Mode.KILLER};
    private static final String AUTO_CHECK = "auto_check", PRUNE = "prune_notes";
    private static final String FEEDBACK = "cell_feedback", SOUND = "game_sound";
    private static final String PREFERENCES = "preferences", APPEARANCE = "appearance";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (clockStarted < 0) return;
            long now = SystemClock.elapsedRealtime();
            long elapsed = elapsed(now);
            if (elapsed / 5000 != game.millis / 5000) {
                snapshotTime(now);
                store.save(game);
            }
            refreshTime(now);
            handler.postDelayed(this, 250);
        }
    };
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface serif = Typeface.create("serif", Typeface.BOLD);
    private Palette p;
    private Catalog catalog;
    private Store store;
    private SharedPreferences preferences;
    private GameSounds sounds;
    private Screen screen = Screen.HOME;
    private Screen gameReturn = Screen.HOME;
    private Screen settingsReturn = Screen.HOME;
    private YearMonth month;
    private LocalDate day, renderedToday;
    private Puzzle.Mode statFilter;
    private Game game;
    private Rules.Hint preview;
    private boolean foreground, paused, resultVisible;
    private Dialog activePopup;
    private long clockStarted = -1;

    private LinearLayout root, content, hintPanel;
    private BoardView board;
    private TextView time, errors, noteButton, undoButton, eraseButton, hintButton;
    private TextView[] counts;

    @Override
    protected void attachBaseContext(Context base) {
        Appearance appearance = Appearance.read(base.getSharedPreferences(PREFERENCES, MODE_PRIVATE));
        if (appearance != Appearance.SYSTEM) {
            Configuration override = new Configuration();
            int systemUiMode = base.getResources().getConfiguration().uiMode;
            override.uiMode = (systemUiMode & ~Configuration.UI_MODE_NIGHT_MASK) | appearance.nightMode;
            base = base.createConfigurationContext(override);
        }
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        p = new Palette(this);
        store = new Store(this);
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE);
        if (!preferences.contains(FEEDBACK)) {
            preferences.edit().putBoolean(FEEDBACK, autoCheck()).apply();
        }
        sounds = new GameSounds(this);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        int decorFlags = p.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            decorFlags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        }
        getWindow().getDecorView().setSystemUiVisibility(decorFlags);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        try {
            catalog = new Catalog(new InputStreamReader(getAssets().open("puzzles.txt"),
                    StandardCharsets.US_ASCII));
        } catch (IOException error) {
            throw new IllegalStateException("无法加载内置题库", error);
        }
        day = LocalDate.now();
        month = YearMonth.from(day);
        if (saved != null) {
            screen = Screen.valueOf(saved.getString("screen", Screen.HOME.name()));
            gameReturn = Screen.valueOf(saved.getString("return", Screen.HOME.name()));
            settingsReturn = Screen.valueOf(saved.getString("settingsReturn", Screen.HOME.name()));
            day = LocalDate.parse(saved.getString("date", day.toString()));
            month = YearMonth.from(day);
            String id = saved.getString("game");
            if (id != null) game = store.byId(catalog, id);
            String filter = saved.getString("filter");
            if (filter != null) statFilter = Puzzle.Mode.forCode(filter);
            if (screen == Screen.GAME && game == null) screen = gameReturn;
        }
        render();
        if (screen == Screen.GAME && saved != null) {
            if (game.status == Game.PLAYING && saved.getBoolean("paused")) pauseGame();
            if (game.status != Game.PLAYING && saved.getBoolean("resultVisible")) showGameResult();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        if (screen != Screen.GAME && !LocalDate.now().equals(renderedToday)) render();
        startClock();
    }

    @Override
    protected void onPause() {
        foreground = false;
        stopClock();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        if (activePopup != null) {
            activePopup.setOnDismissListener(null);
            activePopup.dismiss();
        }
        sounds.release();
        store.close();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("screen", screen.name());
        state.putString("return", gameReturn.name());
        state.putString("settingsReturn", settingsReturn.name());
        state.putString("date", day.toString());
        state.putBoolean("paused", paused);
        state.putBoolean("resultVisible", resultVisible);
        if (game != null) state.putString("game", game.id);
        if (statFilter != null) state.putString("filter", statFilter.code);
    }

    @Override
    @SuppressWarnings("deprecation")
    @SuppressLint("GestureBackNavigation") // Compatibility path before OnBackInvokedDispatcher.
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        switch (screen) {
            case GAME -> leaveGame();
            case SETTINGS -> navigate(settingsReturn);
            case DAILY, STATS -> navigate(Screen.HOME);
            case HOME -> finish();
        }
    }

    private void navigate(Screen destination) {
        if (screen == Screen.GAME && screen != destination) stopClock();
        screen = destination;
        render();
    }

    private void render() {
        renderedToday = LocalDate.now();
        root = column();
        root.setBackgroundColor(p.page);
        if (Build.VERSION.SDK_INT >= 29) root.setForceDarkAllowed(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        content = column();
        int horizontal = screen == Screen.GAME ? 14 : 19;
        content.setPadding(p.dp(horizontal), p.dp(10), p.dp(horizontal), p.dp(20));
        int available = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(available, p.dp(screen == Screen.GAME ? 520 : 555));
        scroll.addView(content, new ScrollView.LayoutParams(width, WRAP, Gravity.CENTER_HORIZONTAL));
        switch (screen) {
            case HOME -> home();
            case DAILY -> daily();
            case STATS -> stats();
            case SETTINGS -> settings();
            case GAME -> gameScreen();
        }
        if (screen == Screen.HOME || screen == Screen.DAILY || screen == Screen.STATS) navigation();
        setContentView(root);
        root.requestApplyInsets();
    }

    private void home() {
        LinearLayout header = row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_sudoku);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(icon, new LinearLayout.LayoutParams(p.dp(39), p.dp(39)));
        TextView brand = text("方格数独", 19, p.ink, medium);
        brand.setPadding(p.dp(9), 0, 0, 0);
        weight(header, brand);
        header.addView(button("设置", p.paper, p.moss, p.line, this::openSettings), layout(62, 43));
        content.addView(header);
        space(22);

        LinearLayout hero = card(p.softMoss, 25, 0);
        TextView kicker = text("9 × 9  ·  五档难度", 13, p.moss, medium);
        hero.addView(kicker);
        TextView title = text("经典数独", 36, p.ink, serif);
        margin(hero, title, 6);
        margin(hero, text("填满每一行、每一列和每一宫。", 15, p.muted, null), 5);
        Game previous = store.active(catalog, Puzzle.Mode.CLASSIC, "");
        if (previous != null) {
            margin(hero, button("未完成经典  ·  " + clock(previous.millis), p.moss, p.onMoss, 0,
                    () -> openInterrupted(previous, Screen.HOME)), 18, 49);
        } else {
            margin(hero, button("开始经典", p.moss, p.onMoss, 0,
                    () -> pickLevel(Puzzle.Mode.CLASSIC, false)), 18, 49);
        }
        content.addView(hero);
        space(23);
        content.addView(text("更多玩法", 18, p.ink, medium));
        margin(content, modeCard(Puzzle.Mode.CASUAL, "6×6", "小棋盘 · 2×3 宫"), 10);
        margin(content, modeCard(Puzzle.Mode.SHAPE, "◇", "三类对称初始图形"), 8);
        margin(content, modeCard(Puzzle.Mode.KILLER, "∑", "按笼和推理"), 8);
        margin(content, button("打开今日挑战", p.paper, p.moss, p.line, () -> {
            day = LocalDate.now();
            month = YearMonth.from(day);
            navigate(Screen.DAILY);
        }), 12, 47);
    }

    private LinearLayout modeCard(Puzzle.Mode mode, String mark, String subtitle) {
        Game previous = store.active(catalog, mode, "");
        String detail = previous == null ? subtitle : "未完成  ·  " + clock(previous.millis);
        LinearLayout entry = row();
        entry.setPadding(p.dp(13), p.dp(10), p.dp(12), p.dp(10));
        entry.setMinimumHeight(p.dp(63));
        entry.setBackground(p.ripple(p.paper, 17, p.line));
        entry.setOnClickListener(v -> {
            if (previous == null) pickLevel(mode, false);
            else openInterrupted(previous, Screen.HOME);
        });
        entry.setFocusable(true);
        entry.setContentDescription(mode.label + "，" + detail);
        TextView tile = text(mark, 19, p.moss, medium);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(p.shape(p.softMoss, 11, 0));
        entry.addView(tile, layout(42, 42));
        LinearLayout words = column();
        words.setPadding(p.dp(11), 0, p.dp(6), 0);
        words.addView(text(mode.label, 17, p.ink, medium));
        margin(words, text(detail, 12, p.muted, null), 2);
        weight(entry, words);
        entry.addView(text("›", 26, p.moss, null));
        return entry;
    }

    private void openInterrupted(Game previous, Screen from) {
        Popup popup = new Popup("未完成的对局");
        popup.add(interruptedSummary(previous), 15);
        popup.action("继续游戏", ActionStyle.PRIMARY, () -> enterGame(previous, from));
        popup.action("结束本局并开新局", ActionStyle.DANGER, () -> {
            if (from == Screen.DAILY) {
                confirmReplacement(true, () -> enterGame(store.start(previous.puzzle, previous.date), from));
            } else {
                pickLevel(previous.puzzle.mode, true);
            }
        });
        popup.action("取消", ActionStyle.QUIET, null);
        popup.show();
    }

    private LinearLayout interruptedSummary(Game game) {
        LinearLayout summary = card(p.ambient, 16, 0);
        Puzzle puzzle = game.puzzle;
        summary.addView(text(puzzle.mode.label + " · " + puzzle.mode.levels.get(puzzle.level), 17, p.ink, medium));
        if (!game.date.isEmpty()) margin(summary, text(game.date, 13, p.muted, null), 5);

        int filled = 0;
        int total = 0;
        for (int i = 0; i < game.values.length; i++) {
            if (puzzle.givens[i] == 0) {
                total++;
                if (game.values[i] != 0) filled++;
            }
        }
        LinearLayout details = row();
        weight(details, text("用时 " + clock(game.millis), 13, p.muted, medium));
        details.addView(text("已填 " + filled + " / " + total, 13, p.moss, medium));
        margin(summary, details, 10);
        ClipDrawable fill = new ClipDrawable(p.shape(p.moss, 3, 0), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable progress = new LayerDrawable(new Drawable[] {p.shape(p.line, 3, 0), fill});
        progress.setLevel(10_000 * filled / Math.max(total, 1));
        View track = new View(this);
        track.setBackground(progress);
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        margin(summary, track, 8, 5);
        return summary;
    }

    private void pickLevel(Puzzle.Mode mode, boolean replace) {
        if (mode.levels.size() == 1) {
            startMode(mode, 0, replace);
            return;
        }
        showChoices(mode.label + " · " + (mode == Puzzle.Mode.SHAPE ? "选择图形" : "选择难度"),
                mode.levels.toArray(new String[0]), -1, choice -> startMode(mode, choice, replace));
    }

    private void startMode(Puzzle.Mode mode, int level, boolean replace) {
        Runnable start = () -> {
            Puzzle puzzle = store.choose(catalog.choices(mode, level), mode, level);
            enterGame(store.start(puzzle, ""), Screen.HOME);
        };
        if (replace) confirmReplacement(false, start);
        else start.run();
    }

    private void confirmReplacement(boolean daily, Runnable start) {
        Popup popup = new Popup("结束本局并开新局？");
        popup.message(daily ? "本局进度会清空，仍使用当天的题目。"
                : "本局进度会清空，并换一道新题。");
        popup.action("开新局", ActionStyle.DANGER, start);
        popup.action("保留原局", ActionStyle.PRIMARY, null);
        popup.show();
    }

    private void daily() {
        pageHeader("每日挑战", "每个日期一局，可补做往期关卡。");
        space(20);
        LinearLayout calendar = card(p.paper, 19, p.line);
        LinearLayout monthBar = row();
        boolean canGoBack = month.isAfter(YearMonth.from(Catalog.dailyStart()));
        boolean canGoForward = month.isBefore(YearMonth.from(renderedToday));
        TextView back = button("‹", p.ambient, p.moss, 0, () -> changeMonth(-1));
        back.setContentDescription("上个月");
        enabled(back, canGoBack);
        monthBar.addView(back, layout(43, 43));
        TextView heading = text(month.getYear() + " 年 " + month.getMonthValue() + " 月", 18, p.ink, medium);
        heading.setGravity(Gravity.CENTER);
        weight(monthBar, heading);
        TextView next = button("›", p.ambient, p.moss, 0, () -> changeMonth(1));
        next.setContentDescription("下个月");
        enabled(next, canGoForward);
        monthBar.addView(next, layout(43, 43));
        calendar.addView(monthBar);

        Map<LocalDate, Integer> marks = store.dailyMarks(month.atDay(1), month.atEndOfMonth());
        LinearLayout weekdays = row();
        for (String label : new String[] {"一", "二", "三", "四", "五", "六", "日"}) {
            TextView weekday = text(label, 13, p.muted, medium);
            weekday.setGravity(Gravity.CENTER);
            weekdays.addView(weekday, new LinearLayout.LayoutParams(0, p.dp(31), 1));
        }
        margin(calendar, weekdays, 10);
        int offset = month.atDay(1).getDayOfWeek().getValue() - 1;
        int weeks = (offset + month.lengthOfMonth() + 6) / 7;
        for (int week = 0; week < weeks; week++) {
            LinearLayout weekRow = row();
            for (int col = 0; col < 7; col++) {
                int number = week * 7 + col - offset + 1;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, p.dp(45), 1);
                lp.setMargins(p.dp(1), p.dp(1), p.dp(1), p.dp(1));
                if (number < 1 || number > month.lengthOfMonth()) {
                    weekRow.addView(new View(this), lp);
                    continue;
                }
                LocalDate choice = month.atDay(number);
                Integer mark = marks.get(choice);
                boolean selected = choice.equals(day);
                boolean won = mark != null && mark == Game.WON;
                boolean active = mark != null && mark == Game.PLAYING;
                TextView date = button(Integer.toString(number) + (won ? " ✓" : active ? " ·" : ""),
                        selected ? p.moss : won ? p.softMoss : p.paper,
                        selected ? p.onMoss : p.ink, choice.equals(renderedToday) && !selected ? p.moss : 0,
                        () -> {
                            day = choice;
                            render();
                        });
                date.setTextSize(14);
                date.setPadding(0, 0, 0, 0);
                date.setContentDescription(choice + (won ? " 已完成" : active ? " 未完成" : ""));
                enabled(date, available(choice));
                weekRow.addView(date, lp);
            }
            calendar.addView(weekRow);
        }
        content.addView(calendar);
        if (!available(day)) {
            margin(content, text("当天还没有开放挑战。", 15, p.muted, null), 15);
            return;
        }
        Puzzle puzzle = catalog.daily(day);
        String dateKey = day.toString();
        Game won = store.dailyWin(catalog, dateKey);
        Game active = store.active(catalog, Puzzle.Mode.DAILY, dateKey);
        LinearLayout detail = card(p.softMoss, 19, 0);
        detail.addView(text(day.getMonthValue() + " 月 " + day.getDayOfMonth() + " 日  ·  "
                + puzzle.mode.levels.get(puzzle.level), 18, p.ink, medium));
        if (won != null) {
            margin(detail, button("查看已完成棋盘", p.moss, p.onMoss, 0,
                    () -> enterGame(won, Screen.DAILY)), 11, 48);
        } else if (active != null) {
            margin(detail, button("未完成挑战  ·  " + clock(active.millis), p.moss, p.onMoss, 0,
                    () -> openInterrupted(active, Screen.DAILY)), 11, 48);
        } else {
            boolean retry = marks.get(day) != null;
            margin(detail, button(retry ? "重新挑战" : "开始挑战", p.moss, p.onMoss, 0,
                    () -> enterGame(store.start(puzzle, dateKey), Screen.DAILY)), 11, 48);
        }
        margin(content, detail, 15);
    }

    private boolean available(LocalDate date) {
        return !date.isBefore(Catalog.dailyStart()) && !date.isAfter(renderedToday);
    }

    private void changeMonth(int delta) {
        month = month.plusMonths(delta);
        day = month.equals(YearMonth.from(renderedToday)) ? renderedToday : month.atDay(1);
        render();
    }

    private void stats() {
        pageHeader("游戏统计", "当前设备上的完赛记录。");
        margin(content, button(statFilter == null ? "全部玩法 ▾" : statFilter.label + " ▾",
                p.paper, p.moss, p.line, this::pickStats), 19, 47);
        Store.Stats stats = store.stats(statFilter, renderedToday);
        int finished = stats.wins + stats.losses;
        String winRate = finished == 0 ? "—" : Math.round(stats.wins * 100f / finished) + "%";
        metricRow("完赛局数", Integer.toString(finished), "通关率", winRate);
        metricRow("最佳用时", stats.wins == 0 ? "—" : clock(stats.bestMillis),
                "平均用时", stats.wins == 0 ? "—" : clock(stats.totalWinMillis / stats.wins));
        LinearLayout streak = card(p.softMoss, 18, 0);
        streak.addView(text("每日连胜", 14, p.moss, medium));
        margin(streak, text(stats.dailyStreak + " 天", 31, p.ink, serif), 6);
        margin(content, streak, 10);
    }

    private void pickStats() {
        Puzzle.Mode[] modes = Puzzle.Mode.values();
        String[] labels = new String[modes.length + 1];
        labels[0] = "全部玩法";
        for (int i = 0; i < modes.length; i++) labels[i + 1] = modes[i].label;
        int selected = statFilter == null ? 0 : statFilter.ordinal() + 1;
        showChoices("筛选玩法", labels, selected, which -> {
            statFilter = which == 0 ? null : modes[which - 1];
            render();
        });
    }

    private void metricRow(String firstLabel, String first, String secondLabel, String second) {
        LinearLayout metrics = row();
        weight(metrics, metric(firstLabel, first));
        metrics.addView(new View(this), layout(10, 1));
        weight(metrics, metric(secondLabel, second));
        margin(content, metrics, 10);
    }

    private LinearLayout metric(String label, String value) {
        LinearLayout tile = card(p.paper, 18, p.line);
        tile.addView(text(label, 14, p.muted, medium));
        margin(tile, text(value, 29, p.ink, serif), 6);
        return tile;
    }

    private void openSettings() {
        settingsReturn = screen;
        navigate(Screen.SETTINGS);
    }

    private void settings() {
        LinearLayout top = row();
        top.addView(backButton(), layout(53, 45));
        TextView title = text("设置", 23, p.ink, medium);
        title.setPadding(p.dp(11), 0, 0, 0);
        weight(top, title);
        content.addView(top);
        space(19);
        Appearance appearance = Appearance.read(preferences);
        TextView appearanceSetting = button("外观", p.paper, p.ink, p.line,
                () -> pickAppearance(appearance));
        appearanceSetting.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        appearanceSetting.setTextSize(17);
        appearanceSetting.setPadding(p.dp(15), 0, p.dp(15), 0);
        appearanceSetting.setText("外观  ·  " + appearance.label);
        appearanceSetting.setMinHeight(p.dp(52));
        content.addView(appearanceSetting, new LinearLayout.LayoutParams(MATCH, WRAP));
        space(10);
        setting("显示每格正误", "填数后标记正误，正确格会锁定。关闭后暂停计错，新的填数可自行修改。", FEEDBACK);
        space(10);
        setting("三次错误结束", "开启逐格反馈时，累计三次错误即结束本局。", AUTO_CHECK);
        space(10);
        setting("游戏音效", "播放落子、正误反馈和通关音效。", SOUND);
        space(10);
        setting("自动清理笔记", "落子后移除相关格子的同一候选数字。显示正误时，只在填对后清理。", PRUNE);
    }

    private void pickAppearance(Appearance current) {
        Appearance[] choices = Appearance.values();
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = choices[i].label;
        showChoices("外观", labels, current.ordinal(), index -> {
            Appearance chosen = choices[index];
            if (chosen != current) {
                preferences.edit().putString(APPEARANCE, chosen.name()).apply();
                recreate();
            }
        });
    }

    private void setting(String label, String description, String key) {
        LinearLayout tile = card(p.paper, 18, p.line);
        Switch toggle = new Switch(this);
        toggle.setText(label);
        toggle.setTextColor(p.ink);
        toggle.setTextSize(17);
        toggle.setTypeface(medium);
        toggle.setMinimumHeight(p.dp(42));
        toggle.setChecked(preferences.getBoolean(key, true));
        toggle.setOnCheckedChangeListener((view, enabled) ->
                preferences.edit().putBoolean(key, enabled).apply());
        tile.addView(toggle, new LinearLayout.LayoutParams(MATCH, WRAP));
        margin(tile, text(description, 14, p.muted, null), 4);
        content.addView(tile);
    }

    private void enterGame(Game game, Screen from) {
        this.game = game;
        gameReturn = from;
        preview = null;
        paused = false;
        navigate(Screen.GAME);
        startClock();
    }

    private void leaveGame() {
        stopClock();
        preview = null;
        navigate(gameReturn);
        game = null;
    }

    private void gameScreen() {
        if (showFeedback() && game.status == Game.PLAYING && game.confirmVisibleAnswers()) {
            store.save(game);
        }
        Puzzle puzzle = game.puzzle;
        LinearLayout header = row();
        header.addView(backButton(), layout(53, 44));
        LinearLayout title = column();
        title.setPadding(p.dp(10), 0, 0, 0);
        title.addView(text(puzzle.mode.label, 22, p.ink, medium));
        String detail = game.date.isEmpty() ? puzzle.mode.levels.get(puzzle.level)
                : game.date + "   " + puzzle.mode.levels.get(puzzle.level);
        margin(title, text(detail, 12, p.muted, null), 2);
        weight(header, title);
        if (game.status == Game.PLAYING) {
            header.addView(button("暂停", p.paper, p.moss, p.line, this::pauseGame), layout(60, 44));
        }
        content.addView(header);
        space(11);
        LinearLayout status = row();
        status.setPadding(p.dp(12), 0, p.dp(12), 0);
        status.setMinimumHeight(p.dp(42));
        status.setBackground(p.shape(p.ambient, 12, 0));
        errors = text("", 13, p.muted, medium);
        weight(status, errors);
        time = text("", 15, p.ink, medium);
        status.addView(time);
        content.addView(status);
        space(9);
        board = new BoardView(this, p, game, this::selectCell);
        content.addView(board, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (game.status != Game.PLAYING) {
            TextView result = button("返回" + (gameReturn == Screen.DAILY ? "日历" : "首页"),
                    p.moss, p.onMoss, 0, this::leaveGame);
            margin(content, result, 15, 49);
            counts = null;
            hintPanel = null;
            refreshGame();
            return;
        }
        space(11);
        LinearLayout toolbar = row();
        undoButton = button("撤销", p.paper, p.moss, p.line,
                () -> change(game.undo(), GameSounds.Cue.MOVE));
        eraseButton = button("擦除", p.paper, p.moss, p.line,
                () -> change(game.erase(), GameSounds.Cue.MOVE));
        noteButton = button("笔记", p.paper, p.moss, p.line, () -> {
            game.noteMode = !game.noteMode;
            change(true, null);
        });
        hintButton = button("提示", p.softGold, p.gold, 0, this::showHint);
        for (TextView item : new TextView[] {undoButton, eraseButton, noteButton, hintButton}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, p.dp(46), 1);
            lp.setMargins(p.dp(2), 0, p.dp(2), 0);
            toolbar.addView(item, lp);
        }
        content.addView(toolbar);
        space(10);
        LinearLayout keypad = row();
        counts = new TextView[puzzle.size];
        for (int i = 0; i < puzzle.size; i++) {
            int digit = i + 1;
            LinearLayout key = column();
            key.setGravity(Gravity.CENTER);
            key.setBackground(p.ripple(p.paper, 10, p.line));
            key.setOnClickListener(v -> enterNumber(digit));
            key.setFocusable(true);
            key.setSoundEffectsEnabled(false);
            TextView number = text(Integer.toString(digit), 23, p.moss, medium);
            number.setGravity(Gravity.CENTER);
            key.addView(number);
            counts[i] = text("", 10, p.muted, null);
            counts[i].setGravity(Gravity.CENTER);
            key.addView(counts[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, p.dp(57), 1);
            lp.setMargins(p.dp(2), 0, p.dp(2), 0);
            keypad.addView(key, lp);
        }
        content.addView(keypad);
        hintPanel = card(p.softGold, 15, 0);
        margin(content, hintPanel, 12);
        refreshGame();
    }

    private void selectCell(int cell) {
        if (game.status != Game.PLAYING) return;
        game.selected = cell;
        preview = null;
        persist();
        refreshGame();
    }

    private void enterNumber(int digit) {
        int matchingCell = game.nextMatchingCell(digit);
        if (matchingCell >= 0) {
            selectCell(matchingCell);
            return;
        }
        boolean feedback = showFeedback();
        if (!game.enter(digit, feedback, autoCheck(), pruneNotes())) return;
        GameSounds.Cue cue = GameSounds.Cue.MOVE;
        if (feedback && !game.noteMode) {
            cue = game.isCorrect(game.selected) ? GameSounds.Cue.CORRECT : GameSounds.Cue.WRONG;
        }
        change(true, cue);
    }

    private void change(boolean changed, GameSounds.Cue cue) {
        if (!changed) return;
        preview = null;
        if (showFeedback()) game.confirmVisibleAnswers();
        if (cue != null && preferences.getBoolean(SOUND, true)) {
            sounds.play(game.status == Game.WON ? GameSounds.Cue.WIN : cue);
        }
        if (game.status != Game.PLAYING) {
            if (clockStarted < 0) {
                store.save(game);
            } else {
                stopClock();
            }
            render();
            showGameResult();
            return;
        }
        persist();
        refreshGame();
    }

    private void showGameResult() {
        boolean won = game.status == Game.WON;
        Popup popup = new Popup(won ? "解题成功" : "本局结束");
        popup.message(won ? "用时 " + clock(game.millis) + "，使用 " + game.hints + " 次填入提示。"
                : "已达到 3 次错误。你可以查看本局棋盘。");
        popup.action("返回", ActionStyle.PRIMARY, this::leaveGame);
        popup.action("查看棋盘", ActionStyle.SECONDARY, null);
        resultVisible = true;
        popup.show(() -> resultVisible = false);
    }

    private void showHint() {
        preview = Rules.hint(game);
        if (preview == null) return;
        game.selected = preview.cell;
        persist();
        refreshGame();
        hintPanel.announceForAccessibility(preview.explanation);
    }

    private void renderHint() {
        hintPanel.removeAllViews();
        hintPanel.setVisibility(preview == null ? View.GONE : View.VISIBLE);
        if (preview == null) return;
        Rules.Hint shown = preview;
        hintPanel.addView(text(shown.explanation, 14, p.ink, null));
        LinearLayout acts = row();
        weight(acts, button("收起", p.paper, p.gold, 0, () -> {
            preview = null;
            refreshGame();
        }));
        acts.addView(new View(this), layout(8, 1));
        String label = shown.kind == Rules.Kind.REPAIR ? "擦除错误"
                : shown.kind == Rules.Kind.REVEAL ? "揭晓一格" : "填入 " + shown.digit;
        Runnable action = shown.kind == Rules.Kind.REPAIR
                ? () -> change(game.erase(), GameSounds.Cue.MOVE)
                : () -> change(game.reveal(shown.cell, pruneNotes()),
                        showFeedback() ? GameSounds.Cue.CORRECT : GameSounds.Cue.MOVE);
        weight(acts, button(label, p.moss, p.onMoss, 0, action));
        margin(hintPanel, acts, 8, 47);
    }

    private void refreshGame() {
        boolean feedback = showFeedback();
        board.showState(feedback, preview);
        if (game.status == Game.WON) {
            errors.setText("已通关");
            errors.setTextColor(p.moss);
        } else if (game.status == Game.FAILED) {
            errors.setText("已达到错误上限");
            errors.setTextColor(p.error);
        } else {
            boolean countErrors = feedback && autoCheck();
            errors.setText(countErrors ? "错误 " + game.mistakes + " / 3"
                    : feedback ? "错误上限关闭" : "逐格反馈关闭");
            errors.setTextColor(game.mistakes > 0 && countErrors ? p.error : p.muted);
        }
        refreshTime(SystemClock.elapsedRealtime());
        if (counts == null) return;
        int keypadAction = game.fixed(game.selected) ? R.string.find_digit : R.string.enter_digit;
        for (int i = 0; i < counts.length; i++) {
            counts[i].setText(getString(R.string.remaining_digits, game.remaining(i + 1, feedback)));
            ((View) counts[i].getParent()).setContentDescription(getString(keypadAction, i + 1));
        }
        noteButton.setText(game.noteMode ? "笔记 · 开" : "笔记");
        noteButton.setBackground(p.ripple(game.noteMode ? p.softMoss : p.paper, 11, p.line));
        noteButton.setSelected(game.noteMode);
        enabled(undoButton, !game.history.isEmpty());
        enabled(eraseButton, game.editable(game.selected)
                && (game.values[game.selected] != 0 || game.notes[game.selected] != 0));
        renderHint();
    }

    private void pauseGame() {
        paused = true;
        stopClock();
        Popup popup = new Popup("游戏已暂停");
        popup.message("当前进度已保存。");
        popup.action("继续游戏", ActionStyle.PRIMARY, null);
        popup.action("离开棋盘", ActionStyle.SECONDARY, this::leaveGame);
        popup.show(() -> {
            paused = false;
            startClock();
        });
    }

    private boolean autoCheck() {
        return preferences.getBoolean(AUTO_CHECK, true);
    }

    private boolean showFeedback() {
        return preferences.getBoolean(FEEDBACK, true);
    }

    private boolean pruneNotes() {
        return preferences.getBoolean(PRUNE, true);
    }

    private void startClock() {
        if (screen != Screen.GAME || game == null || game.status != Game.PLAYING
                || !foreground || paused || clockStarted >= 0) return;
        clockStarted = SystemClock.elapsedRealtime();
        handler.post(tick);
    }

    private void stopClock() {
        if (clockStarted < 0) return;
        snapshotTime(SystemClock.elapsedRealtime());
        clockStarted = -1;
        handler.removeCallbacks(tick);
        store.save(game);
    }

    private long elapsed(long now) {
        return game.millis + (clockStarted >= 0 ? now - clockStarted : 0);
    }

    private void snapshotTime(long now) {
        game.millis = elapsed(now);
        if (clockStarted >= 0) clockStarted = now;
    }

    private void persist() {
        snapshotTime(SystemClock.elapsedRealtime());
        store.save(game);
    }

    private void refreshTime(long now) {
        if (time == null) return;
        String display = clock(elapsed(now));
        if (!display.contentEquals(time.getText())) time.setText(display);
    }

    private String clock(long millis) {
        long seconds = millis / 1000;
        return seconds < 3600
                ? String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60);
    }

    private void navigation() {
        LinearLayout bar = row();
        bar.setBackgroundColor(p.page);
        bar.setPadding(p.dp(15), p.dp(6), p.dp(15), p.dp(8));
        for (Screen page : new Screen[] {Screen.HOME, Screen.DAILY, Screen.STATS}) {
            String label = page == Screen.HOME ? "开始" : page == Screen.DAILY ? "每日" : "统计";
            TextView tab = button(label, screen == page ? p.softMoss : p.page,
                    screen == page ? p.moss : p.muted, 0, () -> {
                        if (screen != page) navigate(page);
                    });
            tab.setSelected(screen == page);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, p.dp(46), 1);
            lp.setMargins(p.dp(3), 0, p.dp(3), 0);
            bar.addView(tab, lp);
        }
        root.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void showChoices(String title, String[] labels, int selected, IntConsumer choose) {
        Popup popup = new Popup(title);
        LinearLayout options = column();
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            boolean current = i == selected;
            LinearLayout option = row();
            option.setMinimumHeight(p.dp(48));
            option.setPadding(p.dp(14), p.dp(9), p.dp(14), p.dp(9));
            option.setBackground(p.ripple(current ? p.softMoss : p.ambient, 11, 0));
            weight(option, text(labels[i], 16, p.ink, medium));
            if (current) {
                TextView check = text("✓", 18, p.moss, medium);
                check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                option.addView(check);
            }
            option.setSelected(current);
            option.setContentDescription(labels[i]);
            option.setFocusable(true);
            option.setSoundEffectsEnabled(false);
            option.setOnClickListener(view -> popup.finish(() -> choose.accept(index)));
            margin(options, option, i == 0 ? 0 : 6);
        }
        popup.add(options, 15);
        popup.action("取消", ActionStyle.QUIET, null);
        popup.show();
    }

    private final class Popup {
        private final Dialog dialog = new Dialog(MainActivity.this);
        private final LinearLayout panel = card(p.paper, 26, p.line);
        private boolean hasActions;

        Popup(String title) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);
            panel.setPadding(p.dp(20), p.dp(19), p.dp(20), p.dp(12));
            LinearLayout heading = row();
            TextView name = text(title, 24, p.ink, medium);
            name.setPadding(0, 0, p.dp(8), 0);
            if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
            weight(heading, name);
            ImageView icon = new ImageView(MainActivity.this);
            icon.setImageResource(R.drawable.ic_sudoku);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            heading.addView(icon, layout(38, 38));
            panel.addView(heading);

            ScrollView viewport = new ScrollView(MainActivity.this);
            viewport.setVerticalScrollBarEnabled(false);
            if (Build.VERSION.SDK_INT >= 29) viewport.setForceDarkAllowed(false);
            viewport.addView(panel, new ScrollView.LayoutParams(MATCH, WRAP));
            dialog.setContentView(viewport);
        }

        void add(View view, int top) {
            margin(panel, view, top);
        }

        void message(String message) {
            LinearLayout body = card(p.ambient, 16, 0);
            body.addView(text(message, 15, p.ink, null));
            add(body, 15);
        }

        void action(String label, ActionStyle style, Runnable callback) {
            boolean primary = style == ActionStyle.PRIMARY;
            boolean quiet = style == ActionStyle.QUIET;
            int color = switch (style) {
                case PRIMARY -> p.onMoss;
                case SECONDARY -> p.moss;
                case DANGER -> p.error;
                case QUIET -> p.muted;
            };
            TextView action = button(label, primary ? p.moss : p.paper, color,
                    primary || quiet ? 0 : p.line, () -> finish(callback));
            action.setTextSize(primary ? 16 : 15);
            action.setMinHeight(p.dp(primary ? 52 : 48));
            action.setPadding(p.dp(12), p.dp(8), p.dp(12), p.dp(8));
            int spacing = hasActions ? 8 : 16;
            if (quiet) spacing = hasActions ? 3 : 7;
            add(action, spacing);
            hasActions = true;
        }

        void finish(Runnable callback) {
            dialog.dismiss();
            if (callback != null) callback.run();
        }

        void show() {
            show(null);
        }

        void show(Runnable onDismiss) {
            activePopup = dialog;
            dialog.setOnDismissListener(ignored -> {
                if (activePopup == dialog) activePopup = null;
                if (onDismiss != null) onDismiss.run();
            });
            dialog.show();
            Window window = dialog.getWindow();
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(p.dark ? 0.67f : 0.44f);
            int available = root.getWidth() - root.getPaddingLeft() - root.getPaddingRight();
            if (available <= 0) available = p.dp(getResources().getConfiguration().screenWidthDp);
            int outerMargin = Math.min(p.dp(36), available / 5);
            window.setLayout(Math.min(p.dp(360), available - outerMargin), WRAP);
        }
    }

    private void pageHeader(String title, String subtitle) {
        LinearLayout row = row();
        weight(row, text(title, 32, p.ink, serif));
        row.addView(button("设置", p.paper, p.moss, p.line, this::openSettings), layout(62, 43));
        content.addView(row);
        margin(content, text(subtitle, 14, p.muted, null), 6);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout card(int fill, int radius, int border) {
        LinearLayout card = column();
        card.setPadding(p.dp(15), p.dp(14), p.dp(15), p.dp(14));
        card.setBackground(p.shape(fill, radius, border));
        return card;
    }

    private TextView text(String label, int size, int color, Typeface face) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(color);
        text.setTextSize(size);
        if (face != null) text.setTypeface(face);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(p.dp(2), 1);
        return text;
    }

    private TextView button(String label, int fill, int color, int border, Runnable click) {
        TextView button = text(label, 15, color, medium);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(p.dp(41));
        button.setPadding(p.dp(4), 0, p.dp(4), 0);
        button.setBackground(p.ripple(fill, 11, border));
        button.setOnClickListener(v -> click.run());
        button.setFocusable(true);
        button.setSoundEffectsEnabled(false);
        return button;
    }

    private TextView backButton() {
        TextView back = button("‹", p.paper, p.moss, p.line, this::goBack);
        back.setTextSize(27);
        back.setContentDescription("返回");
        return back;
    }

    private void enabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1 : 0.42f);
    }

    private void weight(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(0, WRAP, 1));
    }

    private LinearLayout.LayoutParams layout(int w, int h) {
        return new LinearLayout.LayoutParams(p.dp(w), p.dp(h));
    }

    private void margin(LinearLayout parent, View child, int top) {
        margin(parent, child, top, WRAP);
    }

    private void margin(LinearLayout parent, View child, int top, int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, height < 0 ? height : p.dp(height));
        lp.topMargin = p.dp(top);
        parent.addView(child, lp);
    }

    private void space(int height) {
        content.addView(new View(this), new LinearLayout.LayoutParams(1, p.dp(height)));
    }
}
