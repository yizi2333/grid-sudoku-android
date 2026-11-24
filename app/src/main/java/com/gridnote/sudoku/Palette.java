package com.gridnote.sudoku;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;

final class Palette {
    final boolean dark;
    final int page, paper, ink, muted, line, boldLine, moss, onMoss, softMoss, ambient,
            selected, same, gold, softGold, error, softError;
    private final float density;

    Palette(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        dark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        page = color("#F8F5ED", "#182622");
        paper = color("#FFFEF9", "#243630");
        ink = color("#172E28", "#F3F4E9");
        muted = color("#526660", "#B8C5B7");
        line = color("#C5CEC1", "#455E54");
        boldLine = color("#527167", "#73998A");
        moss = color("#146658", "#98DEC6");
        onMoss = color("#FFFFFF", "#132C24");
        softMoss = color("#DAEEE2", "#355B4F");
        ambient = color("#EFF5EB", "#2A4038");
        selected = color("#BBE4CE", "#47786A");
        same = color("#D6EADB", "#396459");
        gold = color("#875018", "#F4BE70");
        softGold = color("#F5E5BD", "#5B4731");
        error = color("#A23626", "#FFAE9C");
        softError = color("#FBE3DA", "#643D34");
    }

    private int color(String light, String night) {
        return Color.parseColor(dark ? night : light);
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    GradientDrawable shape(int fill, float radius, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    RippleDrawable ripple(int fill, float radius, int border) {
        int overlay = dark ? 0x2cffffff : 0x20146558;
        return new RippleDrawable(ColorStateList.valueOf(overlay), shape(fill, radius, border),
                shape(Color.WHITE, radius, 0));
    }
}
