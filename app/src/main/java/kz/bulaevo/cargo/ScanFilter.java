package kz.bulaevo.cargo;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Логика выбора и подтверждения штрихкода, без Android (покрыта юнит-тестами).
 * - берём код ближе всего к центру и только из видимой на экране части кадра;
 * - код принимается, когда прочитан одинаково 2 кадра подряд (защита от ошибочного чтения);
 * - после приёма пауза, чтобы успеть перевести камеру на следующую посылку;
 * - один и тот же код за сеанс сканера второй раз не вставляется.
 */
public final class ScanFilter {

    public static final class Cand {
        public final String value;
        public final float cx, cy;

        public Cand(String value, float cx, float cy) {
            this.value = value;
            this.cx = cx;
            this.cy = cy;
        }
    }

    public enum Type { NONE, ACCEPT, DUPLICATE }

    public static final class Result {
        public static final Result NONE = new Result(Type.NONE, null);
        public final Type type;
        public final String value;

        Result(Type type, String value) {
            this.type = type;
            this.value = value;
        }
    }

    public int confirmFrames = 2;
    public long confirmWindowMs = 900;
    public long cooldownMs = 900;
    public long dupRepeatMs = 2500;
    public int minLength = 5;

    private String pendingValue;
    private int pendingCount;
    private long pendingTime;
    private String lastAccepted;
    private long lastAcceptTime = Long.MIN_VALUE / 4;
    private String lastDup;
    private long lastDupTime = Long.MIN_VALUE / 4;
    private final Set<String> seen = new HashSet<>();
    private int accepted;

    /** Убирает служебные символы (GS и т.п.) и пробелы по краям. null — если ничего не осталось. */
    public static String clean(String raw) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= 0x20 && ch != 0x7F) sb.append(ch);
        }
        String s = sb.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * Выбирает кандидата ближе всего к центру кадра среди тех, что видны в окне просмотра.
     * Окно (viewW x viewH) показывает кадр (imgW x imgH) с обрезкой по центру (FILL_CENTER).
     */
    public static Cand pick(List<Cand> cands, float imgW, float imgH, float viewW, float viewH) {
        if (cands == null || cands.isEmpty() || imgW <= 0 || imgH <= 0) return null;
        float left = 0, top = 0, visW = imgW, visH = imgH;
        if (viewW > 0 && viewH > 0) {
            float scale = Math.max(viewW / imgW, viewH / imgH);
            visW = viewW / scale;
            visH = viewH / scale;
            left = (imgW - visW) / 2f;
            top = (imgH - visH) / 2f;
        }
        float cx0 = imgW / 2f, cy0 = imgH / 2f;
        Cand best = null;
        float bestD = Float.MAX_VALUE;
        for (Cand c : cands) {
            if (c == null || c.value == null) continue;
            if (c.cx < left || c.cx > left + visW || c.cy < top || c.cy > top + visH) continue;
            float dx = c.cx - cx0, dy = c.cy - cy0;
            float d = dx * dx + dy * dy;
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    public Result offer(Cand picked, long now) {
        if (picked == null) return Result.NONE;
        String v = clean(picked.value);
        if (v == null || v.length() < minLength) return Result.NONE;
        if (now - lastAcceptTime < cooldownMs) return Result.NONE;
        if (seen.contains(v)) {
            if (v.equals(lastAccepted)) return Result.NONE; // камера всё ещё на той же посылке
            if (v.equals(lastDup) && now - lastDupTime < dupRepeatMs) return Result.NONE;
            lastDup = v;
            lastDupTime = now;
            return new Result(Type.DUPLICATE, v);
        }
        if (v.equals(pendingValue) && now - pendingTime <= confirmWindowMs) {
            pendingCount++;
        } else {
            pendingValue = v;
            pendingCount = 1;
        }
        pendingTime = now;
        if (pendingCount < confirmFrames) return Result.NONE;
        pendingValue = null;
        pendingCount = 0;
        seen.add(v);
        lastAccepted = v;
        lastAcceptTime = now;
        accepted++;
        return new Result(Type.ACCEPT, v);
    }

    public int acceptedCount() {
        return accepted;
    }

    public void reset() {
        seen.clear();
        pendingValue = null;
        pendingCount = 0;
        lastAccepted = null;
        lastDup = null;
        lastAcceptTime = Long.MIN_VALUE / 4;
        lastDupTime = Long.MIN_VALUE / 4;
        accepted = 0;
    }
}
