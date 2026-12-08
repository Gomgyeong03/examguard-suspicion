package kr.examguard.suspicion;

import java.util.Random;

/** 의존성 없는 자체 점검. 실행: java -cp out kr.examguard.suspicion.SelfTest */
public final class SelfTest {
    static int fails = 0, n = 0;
    static void check(String name, boolean ok) { n++; if (!ok) fails++; System.out.println((ok ? "PASS " : "FAIL ") + name); }

    public static void main(String[] a) {
        System.setProperty("java.awt.headless", "true");
        Config c = new Config(); c.useGlassesTrait = false; c.useItems = false;
        ScoreEngine e = new ScoreEngine(c, 3);
        check("관측이 없으면 사전 로그오즈", Math.abs(e.score(0).llr - Mathx.logit(c.prior)) < 1e-9);

        for (int t = 0; t < 30; t++) e.observe(1, SignalType.TEMPLE, t, 1);
        check("신호가 쌓이면 상한(+5)에서 멈춤", Math.abs(e.score(1).part[SignalType.TEMPLE.ordinal()] - SignalType.TEMPLE.capPos) < 1e-9);
        for (int t = 0; t < 90; t++) e.observe(2, SignalType.TEMPLE, t, 0);
        check("신호가 없으면 음의 상한(-2)에서 멈춤", Math.abs(e.score(2).part[SignalType.TEMPLE.ordinal()] + SignalType.TEMPLE.capNeg) < 1e-9);

        Config cm = new Config(); cm.useGlassesTrait = false; cm.useItems = false;
        ScoreEngine g = new ScoreEngine(cm, 1);
        for (int t = 0; t < 40; t++) for (SignalType ty : new SignalType[]{SignalType.TEMPLE, SignalType.GAZE, SignalType.LED}) g.observe(0, ty, t, 1);
        double cam = 0; for (SignalType ty : new SignalType[]{SignalType.TEMPLE, SignalType.GAZE, SignalType.LED}) cam += g.score(0).part[ty.ordinal()];
        check("웹캠 계열 합산 상한(8) 적용", cam <= cm.camGroupCap + 1e-9);

        Config ctx = new Config(); ctx.useGlassesTrait = false; ctx.useItems = false;
        ScoreEngine h = new ScoreEngine(ctx, 2); h.setGlasses(0, true); h.setGlasses(1, false);
        h.observe(0, SignalType.TEMPLE, 0, 1); h.observe(1, SignalType.TEMPLE, 0, 1);
        check("안경 착용자의 안경 접촉은 덜 의심(문맥 보정)", h.score(0).llr < h.score(1).llr);

        BleLocalizer loc = Simulation.nominalLoc();
        double[] r = new double[loc.size()]; int seat = 7 * Simulation.COLS + 9;
        for (int j = 0; j < r.length; j++) { double v = loc.mean(seat, j); r[j] = v < Simulation.THR ? Double.NaN : v; }
        double[] w = loc.posterior(r); double sum = 0, mx = 0; int arg = -1;
        for (int i = 0; i < w.length; i++) { sum += w[i]; if (w[i] > mx) { mx = w[i]; arg = i; } }
        check("BLE 사후확률 합=1", Math.abs(sum - 1) < 1e-9);
        check("잡음 없는 RSSI에서 정확한 좌석이 1위", arg == seat);
        check("아무 PC도 못 보면 null", loc.posterior(nan(loc.size())) == null);

        int ok = 0;
        for (int t = 0; t < 10; t++) {
            Random rnd = new Random(t); int stu = rnd.nextInt(300);
            var page = Watermark.render(77 + t, 24, Watermark.shiftsFor(stu, 3, 24, 2));
            double[] sh = Watermark.readShifts(page, 77 + t, 24, 0, 24, 1.0);
            var d = Watermark.match(sh, 0, 24, 3, 300, 2);
            if (d.best() == stu && d.z() > 3.3) ok++;
        }
        check("워터마크: 잡음 없는 24줄 사진 10/10 복호", ok == 10);

        var G = LiveScore.Signal.GAZE; var T = LiveScore.Signal.TOUCH; var M = LiveScore.Signal.MULTI;
        check("실시간: 관측이 없으면 -3.89 유지", live(set(), set(), set()).equals("-3.89 -3.89 -3.89"));
        check("실시간: 고개 이탈만 반복하면 4번째에 주의", live(set(G), set(G), set(G), set(G)).equals("-3.20 -2.16 -0.77 0.11"));
        check("실시간: 손 접촉 반복 가중", live(set(T), set(T), set(T)).equals("-1.37 2.42 3.11"));
        check("실시간: 얼굴 2개는 상한에서 멈춤", live(set(M), set(M), set(M)).equals("-0.61 2.11 2.11"));
        check("실시간: 두 행동이 겹쳐 반복되면 우선 확인", live(set(T, G), set(T, G), set(T, G)).equals("-0.67 4.16 6.23"));
        System.out.println(n - fails + "/" + n + " 통과");
        if (fails > 0) System.exit(1);
    }
    static java.util.Set<LiveScore.Signal> set(LiveScore.Signal... s) { return java.util.Set.of(s); }
    /** 창을 차례로 넣었을 때의 점수 나열. */
    @SafeVarargs
    static String live(java.util.Set<LiveScore.Signal>... windows) {
        LiveScore score = new LiveScore();
        var out = new java.util.StringJoiner(" ");
        for (var w : windows) { score.window(w); out.add(String.format(java.util.Locale.US, "%.2f", score.total())); }
        return out.toString();
    }
    static double[] nan(int n) { double[] x = new double[n]; java.util.Arrays.fill(x, Double.NaN); return x; }
}
