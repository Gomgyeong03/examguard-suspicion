package kr.examguard.suspicion;

import java.util.*;

/** 합성 데이터 시뮬레이션. 모든 "참" 파라미터는 가정이며, 실제 시험장 측정으로 교체해야 한다. */
public final class Simulation {
    public static final int ROWS = 15, COLS = 20, N = ROWS * COLS, T = 90, ITEMS = 40;
    public static final double SPACING = 1.2, THR = -90;

    public static final class SimParams {
        public int nCheaters = 6;
        public double activeFrac = 0.5;      // 부정행위자가 실제로 촬영·전달하는 시간 비율
        public double pAdv = 0.5;            // 글래스가 1분 창에서 BLE 광고를 내보낼 확률(미검증!)
        public boolean bleOnlyWhenActive = false;
        public double bgRate = 0.01;         // 정상 응시자 중 같은 제조사 BLE 기기를 지닌 비율(예: 헤드셋)
        public double p1Scale = 1.0;         // 실제 부정행위자 신호 확률 = 가정값 × 배수
        public double nPathTrue = 2.5, sigmaTrue = 6.0;
        public double heteroSd = 0.7;        // 정상 응시자 행동의 개인차(대수정규)
        public double wearerFrac = 0.30;     // 정상 응시자 중 안경 착용 비율
        public double fCopy = 0.30;          // 활동 구간의 어려운 문항 중 답을 베끼는 비율
    }

    public static final class Obs {
        public boolean[] cheater = new boolean[N], wearer = new boolean[N], glassesSeen = new boolean[N];
        public int[] actStart = new int[N], actLen = new int[N];
        public boolean[][][] cam = new boolean[Config.K][N][T];
        public List<List<int[]>> bleSeats = new ArrayList<>();   // t별: 기기마다 후보 좌석
        public List<List<double[]>> bleW = new ArrayList<>();    // t별: 기기마다 사후확률
        public double[] b = new double[ITEMS]; public int[] itemT = new int[ITEMS];
        public boolean[][] correct = new boolean[N][ITEMS];
        public boolean active(int s, int t) { return cheater[s] && t >= actStart[s] && t < actStart[s] + actLen[s]; }
    }

    public static BleLocalizer nominalLoc() { return new BleLocalizer(ROWS, COLS, SPACING, -59, 2.5, 6.0, THR); }

    public static Obs generate(long seed, SimParams sp) {
        Random r = new Random(seed);
        Obs o = new Obs();
        BleLocalizer nom = nominalLoc();
        BleLocalizer tru = new BleLocalizer(ROWS, COLS, SPACING, -59, sp.nPathTrue, sp.sigmaTrue, THR);
        List<Integer> ids = new ArrayList<>(); for (int i = 0; i < N; i++) ids.add(i);
        Collections.shuffle(ids, r);
        for (int c = 0; c < sp.nCheaters; c++) o.cheater[ids.get(c)] = true;
        Config def = new Config();
        double[] h = new double[N];
        boolean[] bg = new boolean[N];
        for (int s = 0; s < N; s++) {
            o.wearer[s] = o.cheater[s] || r.nextDouble() < sp.wearerFrac;
            o.glassesSeen[s] = r.nextDouble() < (o.wearer[s] ? 0.97 : 0.03);
            h[s] = Math.exp(r.nextGaussian() * sp.heteroSd - sp.heteroSd * sp.heteroSd / 2);
            bg[s] = !o.cheater[s] && r.nextDouble() < sp.bgRate;
            if (o.cheater[s]) {
                o.actLen[s] = (int) Math.round(sp.activeFrac * T);
                o.actStart[s] = o.actLen[s] >= T ? 0 : r.nextInt(T - o.actLen[s] + 1);
            }
        }
        for (SignalType ty : SignalType.values()) {
            int k = ty.ordinal(); if (ty == SignalType.BLE) continue;
            for (int s = 0; s < N; s++) for (int t = 0; t < T; t++) {
                double p;
                if (o.active(s, t)) p = Math.min(1, ty.p1 * sp.p1Scale);
                else {
                    p = ty.p0 * (ty == SignalType.LED ? 1 : h[s]);
                    if (o.wearer[s]) p *= def.p0GlassesMult[k];
                }
                o.cam[k][s][t] = r.nextDouble() < Math.min(1, p);
            }
        }
        for (int t = 0; t < T; t++) {
            List<int[]> seats = new ArrayList<>(); List<double[]> ws = new ArrayList<>();
            for (int s = 0; s < N; s++) {
                boolean dev = false;
                if (o.cheater[s]) dev = r.nextDouble() < sp.pAdv && (!sp.bleOnlyWhenActive || o.active(s, t));
                else if (bg[s]) dev = r.nextDouble() < 0.9;
                if (!dev) continue;
                double[] rssi = new double[N];
                for (int j = 0; j < N; j++) {
                    double v = tru.mean(s, j) + r.nextGaussian() * sp.sigmaTrue;
                    rssi[j] = v < THR ? Double.NaN : v;
                }
                double[] w = nom.posterior(rssi);
                if (w == null) continue;
                int m = 0; for (double x : w) if (x > 1e-4) m++;
                int[] si = new int[m]; double[] sw = new double[m]; int q = 0;
                for (int j = 0; j < N; j++) if (w[j] > 1e-4) { si[q] = j; sw[q++] = w[j]; }
                seats.add(si); ws.add(sw);
            }
            o.bleSeats.add(seats); o.bleW.add(ws);
        }
        for (int j = 0; j < ITEMS; j++) { o.b[j] = 0.3 + r.nextGaussian(); o.itemT[j] = Math.min(T - 1, (int) ((j + 1) * T / (ITEMS + 1.0))); }
        for (int s = 0; s < N; s++) {
            double th = r.nextGaussian();
            for (int j = 0; j < ITEMS; j++) {
                double p = Mathx.sigmoid(th - o.b[j]);
                boolean c = r.nextDouble() < p;
                if (!c && o.active(s, o.itemT[j]) && p < 0.6 && r.nextDouble() < sp.fCopy) c = true;
                o.correct[s][j] = c;
            }
        }
        return o;
    }

    /** 엔진을 관측 순서대로 돌리고 snaps 시각의 LLR을 돌려준다. */
    public static double[][] run(Obs o, Config cfg, int[] snaps, ScoreEngine[] holder) { return run(o, cfg, snaps, holder, null); }

    public static double[][] run(Obs o, Config cfg, int[] snaps, ScoreEngine[] holder, double[][][] partsOut) {
        ScoreEngine e = new ScoreEngine(cfg, N);
        for (int s = 0; s < N; s++) e.setGlasses(s, o.glassesSeen[s]);
        double[][] out = new double[snaps.length][N];
        int si = 0;
        double[] x = new double[N];
        for (int t = 0; t < T; t++) {
            for (SignalType ty : SignalType.values()) {
                if (ty == SignalType.BLE) continue;
                int k = ty.ordinal();
                for (int s = 0; s < N; s++) e.observe(s, ty, t, o.cam[k][s][t] ? 1 : 0);
            }
            Arrays.fill(x, 0);
            List<int[]> seats = o.bleSeats.get(t); List<double[]> ws = o.bleW.get(t);
            for (int d = 0; d < seats.size(); d++) for (int q = 0; q < seats.get(d).length; q++) x[seats.get(d)[q]] += ws.get(d)[q];
            for (int s = 0; s < N; s++) e.observe(s, SignalType.BLE, t, Math.min(1, x[s]));
            for (int j = 0; j < ITEMS; j++) if (o.itemT[j] == t) for (int s = 0; s < N; s++) e.observeItem(s, t, o.b[j], o.correct[s][j]);
            while (si < snaps.length && snaps[si] == t) { for (int s = 0; s < N; s++) { ScoreEngine.Score sc = e.score(s); out[si][s] = sc.llr; if (partsOut != null) partsOut[si][s] = sc.part; } si++; }
        }
        if (holder != null) holder[0] = e;
        return out;
    }

    // ---------------- 지표 ----------------
    public static double auc(double[] sc, boolean[] lab) {
        int np = 0, nn = 0; for (boolean b : lab) if (b) np++; else nn++;
        Integer[] idx = new Integer[sc.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingDouble(i -> sc[i]));
        double rankSum = 0; int i = 0;
        while (i < idx.length) {
            int j = i; while (j + 1 < idx.length && sc[idx[j + 1]] == sc[idx[i]]) j++;
            double avg = (i + j) / 2.0 + 1; for (int q = i; q <= j; q++) if (lab[idx[q]]) rankSum += avg;
            i = j + 1;
        }
        return (rankSum - np * (np + 1) / 2.0) / ((double) np * nn);
    }
    public static int hitsAtK(double[] sc, boolean[] lab, int k) {
        Integer[] idx = new Integer[sc.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(sc[b], sc[a]));
        int h = 0; for (int i = 0; i < k; i++) if (lab[idx[i]]) h++;
        return h;
    }
    public static int[] ranksOfPositives(double[] sc, boolean[] lab) {
        Integer[] idx = new Integer[sc.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(sc[b], sc[a]));
        List<Integer> r = new ArrayList<>(); for (int i = 0; i < idx.length; i++) if (lab[idx[i]]) r.add(i + 1);
        return r.stream().mapToInt(Integer::intValue).toArray();
    }
}
