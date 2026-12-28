package com.uniqidindustries.samplesync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A 4x4 pad grid as status light: orange runs while searching, two pads are green when connected and red when not. */
final class PadGrid extends View {
    enum State { SEARCHING, CONNECTED, OFF }

    private static final int STEP_MS = 110;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private State state = State.OFF;

    PadGrid(Context c) {
        super(c);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // the display next to it says the same
    }

    void set(State s) {
        state = s;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float gap = getWidth() * 0.07f, pad = (getWidth() - 3 * gap) / 4;
        int step = (int) (System.currentTimeMillis() / STEP_MS % 16);
        for (int i = 0; i < 16; i++) {
            boolean lit = state == State.SEARCHING ? i == step : i == 6 || i == 9;
            paint.setColor(!lit ? Look.PAD_OFF : state == State.SEARCHING ? Look.ORANGE : state == State.CONNECTED ? Look.GREEN : Look.RED);
            float x = i % 4 * (pad + gap), y = i / 4 * (pad + gap);
            canvas.drawRoundRect(x, y, x + pad, y + pad, pad * 0.18f, pad * 0.18f, paint);
        }
        if (state == State.SEARCHING) postInvalidateDelayed(STEP_MS);
    }
}
