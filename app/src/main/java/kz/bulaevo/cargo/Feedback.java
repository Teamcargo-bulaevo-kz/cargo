package kz.bulaevo.cargo;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Звук и вибрация после скана. */
final class Feedback {
    private final Prefs prefs;
    private final Vibrator vibrator;
    private ToneGenerator tone;

    Feedback(Context c, Prefs prefs) {
        this.prefs = prefs;
        this.vibrator = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
    }

    void ok() {
        beep(ToneGenerator.TONE_PROP_BEEP, 120);
        vibrate(new long[]{0, 60});
    }

    void dup() {
        beep(ToneGenerator.TONE_PROP_NACK, 220);
        vibrate(new long[]{0, 40, 90, 40});
    }

    private void beep(int type, int ms) {
        if (!prefs.get(Prefs.SOUND)) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
            tone.startTone(type, ms);
        } catch (RuntimeException ignored) {
            tone = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void vibrate(long[] pattern) {
        if (!prefs.get(Prefs.VIBRO) || vibrator == null || !vibrator.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
            else vibrator.vibrate(pattern, -1);
        } catch (Exception ignored) {
        }
    }

    void release() {
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }
}
