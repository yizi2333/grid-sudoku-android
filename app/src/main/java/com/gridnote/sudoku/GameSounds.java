package com.gridnote.sudoku;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class GameSounds {
    enum Cue {
        MOVE(R.raw.move), CORRECT(R.raw.correct), WRONG(R.raw.wrong), WIN(R.raw.win);

        final int resource;

        Cue(int resource) {
            this.resource = resource;
        }
    }

    private final SoundPool pool;
    private final Map<Cue, Integer> samples = new EnumMap<>(Cue.class);
    private final Set<Integer> loaded = new HashSet<>();

    GameSounds(Context context) {
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        pool = new SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attributes).build();
        pool.setOnLoadCompleteListener((source, sampleId, status) -> {
            if (status == 0) loaded.add(sampleId);
        });
        for (Cue cue : Cue.values()) samples.put(cue, pool.load(context, cue.resource, 1));
    }

    void play(Cue cue) {
        int sample = samples.get(cue);
        if (loaded.contains(sample)) pool.play(sample, 0.8f, 0.8f, 1, 0, 1.0f);
    }

    void release() {
        pool.setOnLoadCompleteListener(null);
        pool.release();
    }
}
