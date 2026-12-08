package kr.examguard.suspicion;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;

/**
 * 워터마크 문제 화면을 띄우고, 그 화면을 찍은 사진에서 응시번호를 복호하는 로컬 서버.
 * 사용: LeakServer [port]   /   LeakServer --check (모의 촬영 자체 점검)
 * 사진은 메모리에서만 처리하고 저장하지 않는다.
 */
public final class LeakServer {
    static final int ROSTER = 300, LINES = 28, ITEM = 3, SHIFT = 2, SCALE = 2;
    static final long TEXT_SEED = 4242;
    static final int PAGE_W = Watermark.WIDTH, PAGE_H = Watermark.Y0 + LINES * Watermark.PITCH + 16;
    /** 이 둘을 모두 넘어야 한 명으로 지목한다(워터마크 없는 화면 100장 모의 시험에서 3.3은 2건을 잘못 지목해 올렸다). */
    static final double MIN_Z = 3.7, MIN_GAP = 0.8;

    static BufferedImage page(int student) {
        return Watermark.render(TEXT_SEED, LINES, Watermark.shiftsFor(student, ITEM, LINES, SHIFT));
    }

    // ---------------- 사진 → 정면 문제 화면 ----------------

    /** corners: 사진 속 문제 화면의 좌상, 우상, 우하, 좌하 (x,y 8개). */
    static float[][] rectify(BufferedImage photo, double[] corners) {
        int w = PAGE_W * SCALE, h = PAGE_H * SCALE;
        double[] m = homography(w, h, corners);
        int pw = photo.getWidth(), ph = photo.getHeight();
        float[][] gray = new float[ph][pw];
        for (int y = 0; y < ph; y++) for (int x = 0; x < pw; x++) {
            int c = photo.getRGB(x, y);
            gray[y][x] = (float) (0.299 * (c >> 16 & 255) + 0.587 * (c >> 8 & 255) + 0.114 * (c & 255));
        }
        float[][] out = new float[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double sum = 0;
            for (int sy = 0; sy < 3; sy++) for (int sx = 0; sx < 3; sx++) { // 큰 사진을 줄일 때의 계단 현상 방지
                double u = x + (sx + 0.5) / 3, v = y + (sy + 0.5) / 3, d = m[6] * u + m[7] * v + 1;
                sum += Watermark.bilinear(gray, (m[0] * u + m[1] * v + m[2]) / d, (m[3] * u + m[4] * v + m[5]) / d);
            }
            out[y][x] = (float) (sum / 9);
        }
        return out;
    }

    /** 사각형 (0,0)-(w,h)를 사진의 네 점으로 보내는 사영 변환 계수 8개. */
    static double[] homography(double w, double h, double[] c) {
        double[][] from = {{0, 0}, {w, 0}, {w, h}, {0, h}};
        double[][] a = new double[8][9];
        for (int i = 0; i < 4; i++) {
            double u = from[i][0], v = from[i][1], x = c[2 * i], y = c[2 * i + 1];
            a[2 * i] = new double[]{u, v, 1, 0, 0, 0, -u * x, -v * x, x};
            a[2 * i + 1] = new double[]{0, 0, 0, u, v, 1, -u * y, -v * y, y};
        }
        for (int col = 0; col < 8; col++) {
            int p = col;
            for (int r = col + 1; r < 8; r++) if (Math.abs(a[r][col]) > Math.abs(a[p][col])) p = r;
            double[] t = a[col]; a[col] = a[p]; a[p] = t;
            if (Math.abs(a[col][col]) < 1e-9) throw new IllegalArgumentException("네 모서리가 올바르지 않습니다");
            for (int r = 0; r < 8; r++) {
                if (r == col) continue;
                double f = a[r][col] / a[col][col];
                for (int k = col; k < 9; k++) a[r][k] -= f * a[col][k];
            }
        }
        double[] m = new double[8];
        for (int i = 0; i < 8; i++) m[i] = a[i][8] / a[i][i];
        return m;
    }

    /** 조명 얼룩 제거: 블록별 밝은 값(종이색)이 255가 되게 나눈다. 복호기는 흰 배경을 가정한다. */
    static void flatten(float[][] a) {
        int h = a.length, w = a[0].length, b = 96;
        int nx = (w + b - 1) / b, ny = (h + b - 1) / b;
        float[][] bg = new float[ny][nx];
        for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            List<Float> v = new ArrayList<>();
            for (int y = j * b; y < Math.min(h, (j + 1) * b); y += 2)
                for (int x = i * b; x < Math.min(w, (i + 1) * b); x += 2) v.add(a[y][x]);
            Collections.sort(v);
            bg[j][i] = Math.max(1, v.get((int) (v.size() * 0.9)));
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double paper = nx > 1 && ny > 1 ? Watermark.bilinear(bg, (double) x / b, (double) y / b) : bg[0][0];
            a[y][x] = (float) Math.min(255, a[y][x] / (paper * 0.92) * 255);
        }
        // 모서리를 바깥으로 찍으면 어두운 배경이 띠로 들어와 줄 위치 계산이 무너진다. 글자 없는 여백은 지운다.
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
            if (y < 12 || y >= h - 12 || x < 10 || x >= w - 10) a[y][x] = 255;
    }

    /** 모서리 클릭 오차로 남은 기울기(위·아래 따로)를, 행 프로파일이 가장 또렷해지는 값으로 편다. */
    static BufferedImage deskew(float[][] a) {
        int h = a.length, w = a[0].length;
        double bestTop = 0, bestBottom = 0, best = -1;
        for (int i = -12; i <= 12; i++) for (int j = -12; j <= 12; j++) {
            double top = i * 0.0015, bottom = j * 0.0015;
            double[] prof = new double[h];
            for (int y = 0; y < h; y++) {
                double slope = top + (bottom - top) * y / h;
                for (int x = 0; x < w; x += 4) {
                    int sy = (int) Math.round(y + slope * (x - w / 2.0));
                    if (sy >= 0 && sy < h) prof[y] += 255 - a[sy][x];
                }
            }
            double sharp = 0;
            for (double p : prof) sharp += p * p;
            if (sharp > best) { best = sharp; bestTop = top; bestBottom = bottom; }
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) {
            double slope = bestTop + (bestBottom - bestTop) * y / h;
            for (int x = 0; x < w; x++) {
                double v = Watermark.bilinear(a, x + 0.5, y + slope * (x - w / 2.0) + 0.5);
                out.getRaster().setSample(x, y, 0, (int) Mathx.clip(Math.round(v), 0, 255));
            }
        }
        return out;
    }

    /** 점수 내림차순 상위 3명 {학생 번호(0부터), z}. 줄을 읽지 못하면 null. */
    static double[][] decode(BufferedImage photo, double[] corners) {
        float[][] a = rectify(photo, corners);
        flatten(a);
        double[] e = Watermark.readShifts(deskew(a), TEXT_SEED, LINES, 0, LINES, SCALE);
        if (e == null) return null;
        double[] u = new double[LINES];
        double e2 = 0;
        for (int i = 0; i < LINES; i++) { u[i] = Mathx.clip(e[i] / SHIFT, -1.5, 1.5); e2 += u[i] * u[i]; }
        double rms = Math.sqrt(Math.max(e2 / LINES, 1e-9));
        double[][] all = new double[ROSTER][];
        for (int s = 0; s < ROSTER; s++) {
            double[] c = new double[LINES];
            for (int i = 0; i < LINES; i++) c[i] = Watermark.bit(s, ITEM, i) == 1 ? 1 : -1;
            double[] ct = Watermark.detrend(c);
            double dot = 0, nn = 0;
            for (int i = 0; i < LINES; i++) { dot += ct[i] * u[i]; nn += ct[i] * ct[i]; }
            all[s] = new double[]{s, dot / (Math.sqrt(nn) * rms)};
        }
        Arrays.sort(all, (x, y) -> Double.compare(y[1], x[1]));
        return Arrays.copyOf(all, 3);
    }

    static boolean confident(double[][] top) {
        return top != null && top[0][1] >= MIN_Z && top[0][1] - top[1][1] >= MIN_GAP;
    }

    static String json(double[][] top) {
        StringBuilder j = new StringBuilder("{\"confident\":").append(confident(top)).append(",\"top\":[");
        if (top != null) for (int i = 0; i < top.length; i++)
            j.append(i > 0 ? "," : "").append(String.format(Locale.US, "{\"s\":%d,\"z\":%.2f}", (int) top[i][0], top[i][1]));
        return j.append("]}").toString();
    }

    // ---------------- 서버 ----------------

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        if (args.length > 0 && args[0].equals("--check")) { check(); return; }
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8788;
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        server.createContext("/", ex -> {
            try (ex) { handle(ex, port); }
        });
        server.start();
        System.out.println("http://localhost:" + port + "/  (Ctrl+C로 종료)");
    }

    private static void handle(HttpExchange ex, int port) throws IOException {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (!("localhost:" + port).equals(host) && !("127.0.0.1:" + port).equals(host)) { send(ex, 403, "text/plain", new byte[0]); return; }
        String path = ex.getRequestURI().getPath(), query = String.valueOf(ex.getRequestURI().getQuery());
        try {
            if (path.equals("/")) {
                send(ex, 200, "text/html; charset=utf-8", LeakServer.class.getResourceAsStream("/leak.html").readAllBytes());
            } else if (path.equals("/page.png")) {
                int s = Integer.parseInt(query.replace("student=", ""));
                if (s < 0 || s >= ROSTER) throw new IllegalArgumentException("번호 범위");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                ImageIO.write(page(s), "png", bo);
                send(ex, 200, "image/png", bo.toByteArray());
            } else if (path.equals("/decode") && ex.getRequestMethod().equals("POST")) {
                double[] corners = Arrays.stream(query.replace("corners=", "").split(",")).mapToDouble(Double::parseDouble).toArray();
                if (corners.length != 8) throw new IllegalArgumentException("모서리 4개가 필요합니다");
                byte[] body = ex.getRequestBody().readNBytes(30_000_000);
                BufferedImage photo = ImageIO.read(new ByteArrayInputStream(body));
                if (photo == null) throw new IllegalArgumentException("이미지를 읽을 수 없습니다");
                send(ex, 200, "application/json", json(decode(photo, corners)).getBytes(StandardCharsets.UTF_8));
            } else {
                send(ex, 404, "text/plain", new byte[0]);
            }
        } catch (IllegalArgumentException e) {
            send(ex, 400, "text/plain; charset=utf-8", String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) ex.getResponseBody().write(body);
    }

    // ---------------- 자체 점검: 비스듬한 촬영 + 조명 얼룩 + 잡음 + 클릭 오차 ----------------

    private static void check() {
        Random r = new Random(7);
        for (double jitter : new double[]{0, 3, 8}) {
            int right = 0, wrong = 0, unsure = 0, n = 60;
            for (int t = 0; t < n; t++) {
                int s = r.nextInt(ROSTER);
                double[][] top = decode(photoOf(page(s), r), jittered(jitter, r));
                if (!confident(top)) unsure++;
                else if ((int) top[0][0] == s) right++;
                else wrong++;
            }
            System.out.printf("모서리 오차 ±%.0f px: 정답 %d, 판단 불가 %d, 오지목 %d (총 %d)%n", jitter, right, unsure, wrong, n);
            if (jitter == 0 && right < n * 0.8) throw new AssertionError("복호율이 낮습니다");
            if (wrong > 0) throw new AssertionError("다른 사람을 지목했습니다");
        }
        // 네 점을 모두 바깥으로, 또는 같은 방향으로 밀어 찍은 경우(실제 클릭에서 흔하다)
        for (double[] d : new double[][]{{-5, -5, 5, -5, 5, 5, -5, 5}, {1, -4, 2, -4, 1, -3, 0, -3}, {5, 5, -5, 5, -5, -5, 5, -5}}) {
            double[] c = CORNERS.clone();
            for (int i = 0; i < 8; i++) c[i] += d[i];
            int right = 0;
            for (int t = 0; t < 10; t++) {
                int s = r.nextInt(ROSTER);
                double[][] top = decode(photoOf(page(s), r), c);
                if (confident(top) && (int) top[0][0] == s) right++;
            }
            System.out.println("한쪽으로 치우친 클릭: 정답 " + right + "/10");
            if (right < 8) throw new AssertionError("치우친 클릭에 약합니다");
        }
        int falseHit = 0;
        for (int t = 0; t < 100; t++)
            if (confident(decode(photoOf(Watermark.render(TEXT_SEED, LINES, null), r), jittered(3, r)))) falseHit++;
        System.out.println("워터마크 없는 화면을 누군가로 지목: " + falseHit + "/100");
    }

    private static final double[] CORNERS = {210, 130, 1190, 175, 1150, 1650, 240, 1600};

    private static double[] jittered(double px, Random r) {
        double[] c = CORNERS.clone();
        for (int i = 0; i < c.length; i++) c[i] += (r.nextDouble() * 2 - 1) * px;
        return c;
    }

    /** 어두운 배경 위에 문제 화면이 비스듬히 놓인 사진을 만든다. */
    private static BufferedImage photoOf(BufferedImage page, Random r) {
        BufferedImage big = new BufferedImage(page.getWidth() * 3, page.getHeight() * 3, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = big.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(page, AffineTransform.getScaleInstance(3, 3), null);
        g.dispose();
        double[] inv = homography(1, 1, CORNERS); // 단위 사각형 → 사진
        double a = inv[0], b = inv[1], c = inv[2], d = inv[3], e = inv[4], f = inv[5], gg = inv[6], hh = inv[7];
        BufferedImage out = new BufferedImage(1400, 1800, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < out.getHeight(); y++) for (int x = 0; x < out.getWidth(); x++) {
            double den = (d * hh - e * gg) * x + (b * gg - a * hh) * y + a * e - b * d;
            double u = ((e - f * hh) * x + (c * hh - b) * y + b * f - c * e) / den;
            double v = ((f * gg - d) * x + (a - c * gg) * y + c * d - a * f) / den;
            double val = 25;
            if (u >= 0 && u < 1 && v >= 0 && v < 1)
                val = (big.getRGB((int) (u * big.getWidth()), (int) (v * big.getHeight())) & 255) * (0.9 - 0.3 * u - 0.1 * v);
            int p = (int) Mathx.clip(val + r.nextGaussian() * 4, 0, 255);
            out.setRGB(x, y, p << 16 | p << 8 | p);
        }
        return Watermark.jpeg(out, 0.75f);
    }
}
