package kr.examguard.suspicion;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Random;

/**
 * 줄 위치 이동(line-shift) 워터마크.
 * 응시자 s, 문항 k, 줄 j마다 비트 b∈{0,1}을 해시로 정하고 줄을 ±shift px 위/아래로 민다.
 * 유출 사진에서 줄 무게중심의 잔차 부호를 읽어 명단의 모든 응시자 코드와 정합 필터로 대조한다.
 * 가정: 복호기는 문항 원문(=기준 렌더링)과 사진에 보이는 줄 범위를 안다(OCR로 정렬 가능하다고 가정).
 * 미검증: 원근 왜곡, 모아레, 롤링셔터, 실제 스마트글래스 영상 압축.
 */
public final class Watermark {
    public static final int PITCH = 24, WIDTH = 480, Y0 = 20;
    static final String[] WORDS = ("for while int sum array index value return public static class void string result system "
            + "queue stack graph query output input analyze compute process thread memory pointer network packet yellow gypsy "
            + "typing quality property pyramid jury equation question probability expected variance gamma").split(" ");

    public static int bit(int student, int item, int line) {
        long z = student * 0x9E3779B97F4A7C15L + item * 0xC2B2AE3D27D4EB4FL + line * 0x165667B19E3779F9L + 12345;
        z ^= z >>> 33; z *= 0xff51afd7ed558ccdL; z ^= z >>> 33; z *= 0xc4ceb9fe1a85ec53L; z ^= z >>> 33;
        return (int) (z & 1);
    }

    static String lineText(long seed, int j) {
        Random r = new Random(seed * 7919 + j);
        StringBuilder sb = new StringBuilder();
        while (sb.length() < 48) sb.append(WORDS[r.nextInt(WORDS.length)]).append(' ');
        return sb.toString();
    }

    /** shifts==null이면 기준(미변형) 렌더링. */
    public static BufferedImage render(long textSeed, int nLines, int[] shifts) {
        int h = Y0 + nLines * PITCH + 16;
        BufferedImage im = new BufferedImage(WIDTH, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = im.createGraphics();
        g.setColor(Color.WHITE); g.fillRect(0, 0, WIDTH, h); g.setColor(Color.BLACK);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("SansSerif", Font.PLAIN, 14));
        for (int j = 0; j < nLines; j++) g.drawString(lineText(textSeed, j), 6, Y0 + j * PITCH + (shifts == null ? 0 : shifts[j]));
        g.dispose();
        return im;
    }

    public static int[] shiftsFor(int student, int item, int nLines, int shiftPx) {
        int[] s = new int[nLines];
        for (int j = 0; j < nLines; j++) s[j] = bit(student, item, j) == 1 ? shiftPx : -shiftPx;
        return s;
    }

    // ---------------- 카메라 모델 ----------------
    public record Camera(double scale, double blurCamPx, double noise, float jpegQ) {}

    public static BufferedImage capture(BufferedImage src, Camera cam, Random rnd) {
        double r = cam.scale;
        double sig = Math.sqrt(sq(0.45 / r) + sq(cam.blurCamPx / r)); // 화면 px 단위 블러(앤티앨리어싱 + 렌즈)
        float[][] b = blur(src, sig);
        int cw = (int) Math.round(src.getWidth() * r), ch = (int) Math.round(src.getHeight() * r);
        double dx = rnd.nextDouble(), dy = rnd.nextDouble();
        BufferedImage out = new BufferedImage(cw, ch, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) {
            double sy = (y + dy) / r, sx = (x + dx) / r;
            double v = bilinear(b, sx, sy) + rnd.nextGaussian() * cam.noise;
            out.getRaster().setSample(x, y, 0, (int) Mathx.clip(Math.round(v), 0, 255));
        }
        return cam.jpegQ >= 1f ? out : jpeg(out, cam.jpegQ);
    }

    static double sq(double a) { return a * a; }

    static float[][] blur(BufferedImage im, double sigma) {
        int w = im.getWidth(), h = im.getHeight();
        float[][] a = new float[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) a[y][x] = im.getRaster().getSample(x, y, 0);
        if (sigma < 0.2) return a;
        int rad = (int) Math.ceil(sigma * 3); double[] k = new double[2 * rad + 1]; double s = 0;
        for (int i = -rad; i <= rad; i++) { k[i + rad] = Math.exp(-i * i / (2 * sigma * sigma)); s += k[i + rad]; }
        for (int i = 0; i < k.length; i++) k[i] /= s;
        float[][] t = new float[h][w], o = new float[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double v = 0; for (int i = -rad; i <= rad; i++) v += k[i + rad] * a[y][Math.min(w - 1, Math.max(0, x + i))];
            t[y][x] = (float) v;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double v = 0; for (int i = -rad; i <= rad; i++) v += k[i + rad] * t[Math.min(h - 1, Math.max(0, y + i))][x];
            o[y][x] = (float) v;
        }
        return o;
    }

    static double bilinear(float[][] a, double x, double y) {
        int h = a.length, w = a[0].length;
        x = Mathx.clip(x - 0.5, 0, w - 1.001); y = Mathx.clip(y - 0.5, 0, h - 1.001);
        int x0 = (int) x, y0 = (int) y; double fx = x - x0, fy = y - y0;
        return a[y0][x0] * (1 - fx) * (1 - fy) + a[y0][x0 + 1] * fx * (1 - fy)
                + a[y0 + 1][x0] * (1 - fx) * fy + a[y0 + 1][x0 + 1] * fx * fy;
    }

    static BufferedImage jpeg(BufferedImage im, float q) {
        try {
            ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = wr.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); p.setCompressionQuality(q);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (MemoryCacheImageOutputStream os = new MemoryCacheImageOutputStream(bo)) {
                wr.setOutput(os); wr.write(null, new IIOImage(im, null, null), p);
            }
            wr.dispose();
            return ImageIO.read(new ByteArrayInputStream(bo.toByteArray()));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // ---------------- 복호 ----------------
    public record Decoded(int best, double z, double second, double[] u, int usedLines) {}

    /** 유출 사진에서 줄 j∈[j0,j1)의 이동 추정치(화면 px)를 읽는다. scaleEst: 사진 배율 추정(±몇 % 오차 허용). */
    public static double[] readShifts(BufferedImage cam, long textSeed, int nLines, int j0, int j1, double scaleEst) {
        BufferedImage ref = render(textSeed, nLines, null);
        double[] refC = new double[nLines];
        double[] refProf = new double[ref.getHeight()];
        for (int y = 0; y < refProf.length; y++) { double q = 0; for (int x = 0; x < ref.getWidth(); x++) q += Math.max(0, 255 - ref.getRaster().getSample(x, y, 0) - 12); refProf[y] = q; }
        for (int j = 0; j < nLines; j++) refC[j] = meanShift(refProf, Y0 + j * PITCH - 4, 0.45 * PITCH);
        int ch = cam.getHeight(), cw = cam.getWidth();
        double[] prof = new double[ch];
        for (int y = 0; y < ch; y++) { double s = 0; for (int x = 0; x < cw; x++) s += Math.max(0, 255 - cam.getRaster().getSample(x, y, 0) - 12); prof[y] = s; }
        // 거친 오프셋: 사진이 문항 영역(사전에 화면 틀로 잘라냄)이라 시작 위치 오차가 ±1.5줄 이내라고 가정하고,
        // 문항 원문의 기준 행 프로파일(줄마다 잉크량이 다름)과 상관이 최대인 오프셋을 고른다.
        int rh = ref.getHeight();
        double bestOff = 0, bestV = -1e18, bestSc = scaleEst;
        for (int kk = -8; kk <= 8; kk++) {
        double sc = scaleEst * (1 + 0.004 * kk);
        double lim = 1.5 * PITCH * sc;
        for (double off = -lim; off <= lim; off += 0.5) {
            double sxy = 0, sx = 0, sy = 0, sxx = 0, syy = 0; int cnt = 0;
            for (int y = 0; y < ch; y++) {
                double ry = (y - off) / sc; if (ry < 0 || ry > rh - 1.001) continue;
                int r0 = (int) ry; double f = ry - r0;
                double rv = refProf[r0] * (1 - f) + refProf[r0 + 1] * f, cv = prof[y];
                sx += rv; sy += cv; sxx += rv * rv; syy += cv * cv; sxy += rv * cv; cnt++;
            }
            if (cnt < 10) continue;
            double cov = sxy / cnt - (sx / cnt) * (sy / cnt);
            double vx = sxx / cnt - sq(sx / cnt), vy = syy / cnt - sq(sy / cnt);
            double v = cov / Math.sqrt(Math.max(vx * vy, 1e-9));
            if (v > bestV) { bestV = v; bestOff = off; bestSc = sc; }
        }
        }
        double a = bestOff, bsl = bestSc;
        double[] c = new double[nLines];
        for (int pass = 0; pass < 2; pass++) {
            double sx = 0, sy = 0, sxx = 0, sxy = 0; int m = 0;
            for (int j = j0; j < j1; j++) {
                double pred = bsl * refC[j] + a, hw = 0.45 * bsl * PITCH;
                c[j] = meanShift(prof, pred, hw);
                if (Double.isNaN(c[j])) continue;
                sx += refC[j]; sy += c[j]; sxx += refC[j] * refC[j]; sxy += refC[j] * c[j]; m++;
            }
            if (m < 3) return null;
            double den = m * sxx - sx * sx;
            bsl = (m * sxy - sx * sy) / den; a = (sy - bsl * sx) / m;
        }
        double[] e = new double[nLines];
        for (int j = j0; j < j1; j++) e[j] = Double.isNaN(c[j]) ? 0 : (c[j] - (a + bsl * refC[j])) / bsl;
        return e;
    }

    /** 가우시안 창 평균이동: 창 중심을 자기 무게중심으로 옮겨 수렴. 기준·사진 양쪽에 같은 정의를 쓴다. */
    static double meanShift(double[] p, double c0, double hw) {
        double c = c0, sg = hw / 2;
        for (int it = 0; it < 8; it++) {
            double s = 0, sy = 0;
            for (int y = (int) Math.floor(c - hw); y <= (int) Math.ceil(c + hw); y++) {
                if (y < 0 || y >= p.length) continue;
                double w = p[y] * Math.exp(-0.5 * sq((y - c) / sg)); s += w; sy += w * y;
            }
            if (s <= 0) return Double.NaN;
            double nc = sy / s; if (Math.abs(nc - c) < 0.01) { c = nc; break; } c = nc;
        }
        return c;
    }

    static double centroid(BufferedImage im, int y0, int y1, int x0) {
        double s = 0, sy = 0;
        for (int y = Math.max(0, y0); y <= Math.min(im.getHeight() - 1, y1); y++) {
            double r = 0; for (int x = 0; x < im.getWidth(); x++) r += 255 - im.getRaster().getSample(x, y, 0);
            s += r; sy += r * y;
        }
        return sy / s;
    }

    static double centroidProf(double[] p, double lo, double hi) {
        double s = 0, sy = 0;
        for (int y = (int) Math.floor(lo); y <= (int) Math.ceil(hi); y++) {
            if (y < 0 || y >= p.length) continue;
            double w = p[y]; s += w; sy += w * y;
        }
        return s > 0 ? sy / s : Double.NaN;
    }

    /** 정합 필터: 명단 전원의 코드와 대조. 사진 정렬 적합(절편·기울기)이 코드 평균/추세를 흡수하므로 후보 코드도 같은 부분공간을 제거한다. */
    public static Decoded match(double[] shifts, int j0, int j1, int item, int roster, double shiftPx) {
        int m = j1 - j0; double[] u = new double[m]; double e2 = 0;
        for (int i = 0; i < m; i++) { u[i] = Mathx.clip(shifts[j0 + i] / shiftPx, -1.5, 1.5); e2 += u[i] * u[i]; }
        double rms = Math.sqrt(Math.max(e2 / m, 1e-9));
        double best = -1e9, second = -1e9; int bi = -1;
        for (int s = 0; s < roster; s++) {
            double[] c = new double[m];
            for (int i = 0; i < m; i++) c[i] = bit(s, item, j0 + i) == 1 ? 1 : -1;
            double[] ct = detrend(c);
            double dot = 0, nn = 0;
            for (int i = 0; i < m; i++) { dot += ct[i] * u[i]; nn += ct[i] * ct[i]; }
            double sc = nn < 1e-9 ? 0 : dot / (Math.sqrt(nn) * rms);
            if (sc > best) { second = best; best = sc; bi = s; } else if (sc > second) second = sc;
        }
        return new Decoded(bi, best, second, u, m);
    }

    /** 상수·일차 성분 제거. */
    static double[] detrend(double[] c) {
        int m = c.length; double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (int i = 0; i < m; i++) { sx += i; sy += c[i]; sxx += (double) i * i; sxy += i * c[i]; }
        double den = m * sxx - sx * sx;
        double b = den == 0 ? 0 : (m * sxy - sx * sy) / den, a = (sy - b * sx) / m;
        double[] o = new double[m];
        for (int i = 0; i < m; i++) o[i] = c[i] - (a + b * i);
        return o;
    }
}
