package kz.bulaevo.cargo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class ScanFilterTest {

    private static ScanFilter.Cand c(String v) {
        return new ScanFilter.Cand(v, 540, 960);
    }

    @Test
    public void cleanRemovesControlChars() {
        assertEquals("YT0731670655274", ScanFilter.clean("\u001D YT0731670655274 \n"));
        assertNull(ScanFilter.clean("  \u001D "));
        assertNull(ScanFilter.clean(null));
    }

    @Test
    public void pickPrefersCenterAndIgnoresInvisible() {
        // Телефон вертикально: кадр 1080x1920, окно клавиатуры широкое 1080x700 -> видна полоса по центру
        ScanFilter.Cand top = new ScanFilter.Cand("SOSED-1234", 540, 200);       // соседняя посылка вне экрана
        ScanFilter.Cand nearEdge = new ScanFilter.Cand("EDGE-12345", 100, 900);
        ScanFilter.Cand center = new ScanFilter.Cand("CENTER-123", 560, 980);
        assertSame(center, ScanFilter.pick(Arrays.asList(top, nearEdge, center), 1080, 1920, 1080, 700));
        assertNull(ScanFilter.pick(Collections.singletonList(top), 1080, 1920, 1080, 700));
        // Без размеров окна весь кадр считается видимым
        assertSame(top, ScanFilter.pick(Collections.singletonList(top), 1080, 1920, 0, 0));
    }

    @Test
    public void needsTwoFramesToAccept() {
        ScanFilter f = new ScanFilter();
        assertEquals(ScanFilter.Type.NONE, f.offer(c("YT0731670655274"), 1000).type);
        ScanFilter.Result r = f.offer(c("YT0731670655274"), 1100);
        assertEquals(ScanFilter.Type.ACCEPT, r.type);
        assertEquals("YT0731670655274", r.value);
        assertEquals(1, f.acceptedCount());
    }

    @Test
    public void misreadResetsConfirmation() {
        ScanFilter f = new ScanFilter();
        f.offer(c("YT0731670655274"), 1000);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("YT0731670655X74"), 1100).type);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("YT0731670655X74"), 1200).type);
    }

    @Test
    public void staleFrameDoesNotConfirm() {
        ScanFilter f = new ScanFilter();
        f.offer(c("YT0731670655274"), 1000);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("YT0731670655274"), 3000).type);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("YT0731670655274"), 3100).type);
    }

    @Test
    public void sameParcelStaysSilentOlderParcelWarns() {
        ScanFilter f = new ScanFilter();
        f.offer(c("AAAA11111"), 0);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("AAAA11111"), 100).type);
        // камеру держат на той же посылке — тишина
        assertEquals(ScanFilter.Type.NONE, f.offer(c("AAAA11111"), 2000).type);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("AAAA11111"), 2100).type);
        // следующая посылка
        f.offer(c("BBBB22222"), 3000);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("BBBB22222"), 3100).type);
        // снова первая — предупреждение, но не чаще раза в 2.5 с
        assertEquals(ScanFilter.Type.DUPLICATE, f.offer(c("AAAA11111"), 5000).type);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("AAAA11111"), 5200).type);
        assertEquals(ScanFilter.Type.DUPLICATE, f.offer(c("AAAA11111"), 8000).type);
        assertEquals(2, f.acceptedCount());
    }

    @Test
    public void cooldownAfterAccept() {
        ScanFilter f = new ScanFilter();
        f.offer(c("AAAA11111"), 0);
        f.offer(c("AAAA11111"), 100);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("BBBB22222"), 300).type);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("BBBB22222"), 400).type);
        f.offer(c("BBBB22222"), 1100);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("BBBB22222"), 1200).type);
    }

    @Test
    public void shortCodesIgnored() {
        ScanFilter f = new ScanFilter();
        f.offer(c("123"), 0);
        assertEquals(ScanFilter.Type.NONE, f.offer(c("123"), 100).type);
    }

    @Test
    public void resetForgetsCodes() {
        ScanFilter f = new ScanFilter();
        f.offer(c("AAAA11111"), 0);
        f.offer(c("AAAA11111"), 100);
        f.reset();
        f.offer(c("AAAA11111"), 200);
        assertEquals(ScanFilter.Type.ACCEPT, f.offer(c("AAAA11111"), 300).type);
    }
}
