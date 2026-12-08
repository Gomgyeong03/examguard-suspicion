package kr.examguard.suspicion;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

/** 실험 실행기: java -cp out kr.examguard.suspicion.Experiments <결과폴더> <반복수> */
public final class Experiments {
    static String dir; static int R;
    static final int[] SNAP = {44, 89};
    static final int K10 = 10;

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        dir = a.length > 0 ? a[0] : "results"; R = a.length > 1 ? Integer.parseInt(a[1]) : 60;
        Files.createDirectories(Paths.get(dir));
        String only = a.length > 2 ? a[2] : "all";
        if (only.equals("all") || only.equals("e1")) e1Ablation();
        if (only.equals("all") || only.equals("e2")) e2Sweep();
        if (only.equals("all") || only.equals("e3")) e3Misspec();
        if (only.equals("all") || only.equals("e4")) e4Ble();
        if (only.equals("all") || only.equals("e5")) e5Watermark();
    }

    record Variant(String name, Config cfg) {}

    static List<Variant> variants() {
        Config b = new Config();
        Config ble = b.only(SignalType.BLE); ble.useGlassesTrait = false; ble.useItems = false;
        Config cam = b.only(SignalType.TEMPLE, SignalType.GAZE, SignalType.LED); cam.useItems = false;
        Config beh = b.only(SignalType.FOCUS); beh.useGlassesTrait = false;
        Config item = b.only(); item.useGlassesTrait = false; item.contextAdjust = false;
        Config nocap = b.copy(); nocap.useCaps = false;
        Config notrait = b.copy(); notrait.useGlassesTrait = false;
        Config noctx = b.copy(); noctx.contextAdjust = false;
        return List.of(new Variant("BLE만", ble), new Variant("웹캠만(시선·접촉·표시등+안경특성)", cam),
                new Variant("창전환+문항적합도", beh), new Variant("문항적합도만", item),
                new Variant("전체 융합", b), new Variant("전체-상한 제거", nocap),
                new Variant("전체-안경특성 제외", notrait), new Variant("전체-안경 문맥보정 제외", noctx));
    }

    record Row(double auc44, double auc89, int hit44, int hit89, int fpAbove0, int tpAbove0, int worstRank) {}

    static Row eval(Simulation.Obs o, Config cfg) {
        double[][] sc = Simulation.run(o, cfg, SNAP, null);
        int fp = 0, tp = 0;
        for (int s = 0; s < Simulation.N; s++) if (sc[1][s] > 0) { if (o.cheater[s]) tp++; else fp++; }
        int[] ranks = Simulation.ranksOfPositives(sc[1], o.cheater);
        return new Row(Simulation.auc(sc[0], o.cheater), Simulation.auc(sc[1], o.cheater),
                Simulation.hitsAtK(sc[0], o.cheater, K10), Simulation.hitsAtK(sc[1], o.cheater, K10), fp, tp, ranks[ranks.length - 1]);
    }

    static String stats(List<Row> rows, int nC) {
        double auc44 = rows.stream().mapToDouble(Row::auc44).average().orElse(0);
        double auc89 = rows.stream().mapToDouble(Row::auc89).average().orElse(0);
        double rec44 = rows.stream().mapToInt(Row::hit44).average().orElse(0) / nC;
        double rec89 = rows.stream().mapToInt(Row::hit89).average().orElse(0) / nC;
        double fp = rows.stream().mapToInt(Row::fpAbove0).average().orElse(0);
        double tp = rows.stream().mapToInt(Row::tpAbove0).average().orElse(0) / nC;
        double[] rr = rows.stream().mapToDouble(Row::hit89).sorted().toArray();
        return String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f,%.2f,%.3f", auc44, auc89, rec44, rec89, fp, tp);
    }
    static final String HDR = "AUC(45분),AUC(90분),상위10명 재현율(45분),상위10명 재현율(90분),LLR>0 정상인원,LLR>0 부정행위자비율";

    static List<Simulation.Obs> gen(Simulation.SimParams sp, long base) {
        return IntStream.range(0, R).parallel().mapToObj(i -> Simulation.generate(base + i, sp)).collect(Collectors.toList());
    }

    static void e1Ablation() throws IOException {
        System.out.println("E1 ablation"); long t0 = System.currentTimeMillis();
        Simulation.SimParams sp = new Simulation.SimParams();
        List<Simulation.Obs> obs = gen(sp, 1000);
        try (PrintWriter w = new PrintWriter(dir + "/e1_ablation.csv", "UTF-8")) {
            w.println("구성," + HDR);
            for (Variant v : variants()) {
                List<Row> rows = obs.parallelStream().map(o -> eval(o, v.cfg)).collect(Collectors.toList());
                w.println(v.name + "," + stats(rows, sp.nCheaters));
                System.out.println("  " + v.name + " " + stats(rows, sp.nCheaters));
            }
        }
        System.out.println("  " + (System.currentTimeMillis() - t0) / 1000 + "s");
    }

    static void e2Sweep() throws IOException {
        System.out.println("E2 sweep pAdv x active");
        try (PrintWriter w = new PrintWriter(dir + "/e2_sweep_adv_active.csv", "UTF-8")) {
            w.println("BLE 광고확률,활동비율,구성," + HDR);
            for (double adv : new double[]{0, 0.2, 0.5, 0.8}) for (double act : new double[]{0.2, 0.5, 1.0}) {
                Simulation.SimParams sp = new Simulation.SimParams(); sp.pAdv = adv; sp.activeFrac = act;
                List<Simulation.Obs> obs = gen(sp, 2000);
                for (Variant v : variants()) {
                    if (!(v.name.equals("전체 융합") || v.name.equals("BLE만") || v.name.startsWith("웹캠만"))) continue;
                    List<Row> rows = obs.parallelStream().map(o -> eval(o, v.cfg)).collect(Collectors.toList());
                    w.println(adv + "," + act + "," + v.name + "," + stats(rows, sp.nCheaters));
                }
                System.out.println("  adv=" + adv + " act=" + act + " done");
            }
        }
    }

    static void e3Misspec() throws IOException {
        System.out.println("E3 misspecification");
        try (PrintWriter w = new PrintWriter(dir + "/e3_misspec.csv", "UTF-8")) {
            w.println("항목,값,구성," + HDR);
            Config full = new Config();
            Config nocap = full.copy(); nocap.useCaps = false;
            for (double sc : new double[]{0.25, 0.5, 1.0, 1.5}) { var sp = new Simulation.SimParams(); sp.p1Scale = sc; row(w, "부정행위 신호 세기 배수", sc, sp, full, nocap); }
            for (double bg : new double[]{0, 0.01, 0.03, 0.06}) { var sp = new Simulation.SimParams(); sp.bgRate = bg; row(w, "BLE 기기 소지 정상 응시자 비율", bg, sp, full, nocap); }
            double[][] env = {{2.0, 4}, {2.5, 6}, {3.2, 8}};
            for (double[] e : env) { var sp = new Simulation.SimParams(); sp.nPathTrue = e[0]; sp.sigmaTrue = e[1]; row(w, "실제 전파환경(n;σ)", e[0] * 100 + e[1], sp, full, nocap); }
            for (double h : new double[]{0.3, 0.7, 1.2}) { var sp = new Simulation.SimParams(); sp.heteroSd = h; row(w, "정상 응시자 행동 개인차 σ", h, sp, full, nocap); }
            for (int nc : new int[]{2, 6, 15}) { var sp = new Simulation.SimParams(); sp.nCheaters = nc; row(w, "부정행위자 수(300명 중)", nc, sp, full, nocap); }
        }
    }
    static void row(PrintWriter w, String item, double val, Simulation.SimParams sp, Config full, Config nocap) {
        List<Simulation.Obs> obs = gen(sp, 3000);
        for (Variant v : List.of(new Variant("전체 융합", full), new Variant("전체-상한 제거", nocap))) {
            List<Row> rows = obs.parallelStream().map(o -> eval(o, v.cfg)).collect(Collectors.toList());
            w.println(item + "," + val + "," + v.name + "," + stats(rows, sp.nCheaters));
        }
        System.out.println("  " + item + "=" + val);
    }

    /** BLE 좌석 위치 추정: 사후확률의 정확도. */
    static void e4Ble() throws IOException {
        System.out.println("E4 BLE localization");
        BleLocalizer nom = Simulation.nominalLoc();
        try (PrintWriter w = new PrintWriter(dir + "/e4_ble_localization.csv", "UTF-8")) {
            w.println("실제 n,실제 σ(dB),좌석 간격(m),1위 좌석 적중률,진짜 좌석 사후확률 평균,사후확률 상위 3좌석 포함률,MAP 오차 중앙값(m),탐지된 비율");
            for (double sp : new double[]{1.0, 1.2, 1.5}) for (double[] env : new double[][]{{2.0, 4}, {2.5, 6}, {3.2, 8}}) {
                BleLocalizer n2 = new BleLocalizer(Simulation.ROWS, Simulation.COLS, sp, -59, 2.5, 6.0, Simulation.THR);
                BleLocalizer tru = new BleLocalizer(Simulation.ROWS, Simulation.COLS, sp, -59, env[0], env[1], Simulation.THR);
                int trials = 600, hit = 0, top3 = 0, det = 0; double mass = 0; List<Double> err = new ArrayList<>();
                Random r = new Random(5);
                for (int t = 0; t < trials; t++) {
                    int s = r.nextInt(Simulation.N); double[] rssi = new double[Simulation.N];
                    for (int j = 0; j < Simulation.N; j++) { double v = tru.mean(s, j) + r.nextGaussian() * env[1]; rssi[j] = v < Simulation.THR ? Double.NaN : v; }
                    double[] p = n2.posterior(rssi); if (p == null) continue; det++;
                    Integer[] idx = new Integer[p.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
                    Arrays.sort(idx, (x, y) -> Double.compare(p[y], p[x]));
                    if (idx[0] == s) hit++; if (idx[0] == s || idx[1] == s || idx[2] == s) top3++;
                    mass += p[s]; err.add(n2.dist(s, idx[0]) <= 0.6 ? 0.0 : n2.dist(s, idx[0]));
                }
                Collections.sort(err);
                w.printf(Locale.US, "%.1f,%.0f,%.1f,%.3f,%.3f,%.3f,%.2f,%.3f%n", env[0], env[1], sp, hit / (double) det, mass / det, top3 / (double) det, err.get(err.size() / 2), det / (double) trials);
            }
        }
    }

    record WmRes(int ok, int amb, int wrong, int n) {}

    static WmRes wm(int nLines, double r, int shift, float q, double noise, int trials, int roster, boolean nullTest, double thr, double margin) {
        int[] c = new int[3];
        IntStream.range(0, trials).parallel().forEach(t -> {
            Random rnd = new Random(t * 131L + nLines * 7 + shift);
            int stu = nullTest ? roster + rnd.nextInt(50) : rnd.nextInt(roster);
            int item = 3;
            var page = Watermark.render(900 + t, nLines, Watermark.shiftsFor(stu, item, nLines, shift));
            var cam = Watermark.capture(page, new Watermark.Camera(r, 0.6, noise, q), rnd);
            double[] e = Watermark.readShifts(cam, 900 + t, nLines, 0, nLines, r * (1 + (rnd.nextDouble() - 0.5) * 0.06));
            var d = Watermark.match(e, 0, nLines, item, roster, shift);
            boolean pass = d.z() > thr;
            synchronized (c) {
                if (!pass) return;
                if (d.z() - d.second() < margin) c[1]++;
                else if (!nullTest && d.best() == stu) c[0]++;
                else c[2]++;
            }
        });
        return new WmRes(c[0], c[1], c[2], trials);
    }

    static void e5Watermark() throws IOException {
        System.out.println("E5 watermark");
        int roster = 300, trials = 100; double thr = 3.3, margin = 0.8;
        try (PrintWriter w = new PrintWriter(dir + "/e5_watermark.csv", "UTF-8")) {
            w.println("조건,보이는 줄 수,카메라 배율(촬영px/화면px),이동량(화면 px),잡음σ,JPEG 품질,정확 식별률,모호(후보 2명 이상),오식별률,시도");
            for (int n : new int[]{8, 12, 16, 24, 32}) for (double r : new double[]{1.0, 0.6, 0.4}) for (int s : new int[]{1, 2, 3}) {
                WmRes x = wm(n, r, s, 0.6f, 4, trials, roster, false, thr, margin);
                w.printf(Locale.US, "기본,%d,%.1f,%d,4,0.6,%.3f,%.3f,%.3f,%d%n", n, r, s, x.ok / (double) x.n, x.amb / (double) x.n, x.wrong / (double) x.n, x.n);
            }
            for (int n : new int[]{12, 16, 24}) for (double r : new double[]{0.6, 0.4}) {
                WmRes x = wm(n, r, 2, 0.35f, 10, trials, roster, false, thr, margin);
                w.printf(Locale.US, "열악(잡음10·JPEG0.35),%d,%.1f,2,10,0.35,%.3f,%.3f,%.3f,%d%n", n, r, x.ok / (double) x.n, x.amb / (double) x.n, x.wrong / (double) x.n, x.n);
            }
            for (int n : new int[]{12, 16, 24}) {
                WmRes x = wm(n, 0.6, 2, 0.6f, 4, 300, roster, true, thr, margin);
                w.printf(Locale.US, "명단 밖 응시자(귀무),%d,0.6,2,4,0.6,0,%.3f,%.3f,%d%n", n, x.amb / (double) x.n, x.wrong / (double) x.n, x.n);
            }
        }
    }
}
