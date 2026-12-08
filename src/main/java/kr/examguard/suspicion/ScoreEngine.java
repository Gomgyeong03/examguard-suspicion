package kr.examguard.suspicion;

import java.util.ArrayList;
import java.util.List;

/**
 * 의심도 점수 엔진.
 * 신호별 로그우도비(LLR)를 더해 "정상 응시자 대비 의심 정도"를 만든다. 자동 판정은 하지 않고 감독관 확인 순위만 낸다.
 * 모든 파라미터는 {@link Config}의 가정값이며, 점수는 보정된 확률이 아니라 상대 순위용이다.
 */
public final class ScoreEngine {
    public static final class Score {
        public double llr, prob;
        /** SignalType 순서 K개 + [K]=안경 특성 + [K+1]=문항 적합도 (상한 적용 후). */
        public double[] part;
    }
    public record Evidence(int student, int t, String kind, double x, double delta) {}

    private final Config cfg;
    private final int n;
    private final double[][] raw;
    private final double[] itemRaw;
    private final Boolean[] glasses;
    private final List<List<double[]>> items = new ArrayList<>();
    public final List<Evidence> evidence = new ArrayList<>();

    public ScoreEngine(Config cfg, int nStudents) {
        this.cfg = cfg; this.n = nStudents;
        raw = new double[n][Config.K]; itemRaw = new double[n]; glasses = new Boolean[n];
        for (int i = 0; i < n; i++) items.add(new ArrayList<>());
    }

    public void setGlasses(int s, boolean seen) { glasses[s] = seen; }

    /** x∈[0,1]: 이번 1분 창에서 신호가 잡혔다는 증거의 세기(웹캠은 0/1, BLE는 좌석 사후확률). */
    public void observe(int s, SignalType ty, int t, double x) {
        int k = ty.ordinal();
        if (!cfg.enabled[k]) return;
        double p1 = cfg.p1[k], p0 = cfg.p0[k];
        if (cfg.contextAdjust && Boolean.TRUE.equals(glasses[s])) p0 = Math.min(0.9, p0 * cfg.p0GlassesMult[k]);
        double d = llr(x, p1, p0);
        raw[s][k] += d;
        if (x >= 0.3 && d > 0) evidence.add(new Evidence(s, t, ty.name(), x, d));
    }

    /** 창 하나의 로그우도비. 실시간 시연({@link LiveScore})도 같은 식을 쓴다. */
    static double llr(double x, double p1, double p0) {
        return x * Math.log(p1 / p0) + (1 - x) * Math.log((1 - p1) / (1 - p0));
    }

    /** 문항 응답 1건. b: 문항 난이도(라쉬 모형, 사전 보정 가정). */
    public void observeItem(int s, int t, double b, boolean correct) {
        List<double[]> list = items.get(s);
        if (cfg.useItems && list.size() >= 8) {
            double theta = estimateTheta(list);
            double p = Mathx.sigmoid(theta - b);
            if (p < 0.6) {
                double q1 = p + cfg.itemF * (1 - p);
                double d = correct ? Math.log(q1 / p) : Math.log((1 - q1) / (1 - p));
                itemRaw[s] += d;
                if (d > 0.5) evidence.add(new Evidence(s, t, "ITEM", 1, d));
            }
        }
        list.add(new double[]{b, correct ? 1 : 0});
    }

    static double estimateTheta(List<double[]> list) {
        double th = 0;
        for (int it = 0; it < 25; it++) {
            double g = 0, h = 0;
            for (double[] e : list) { double p = Mathx.sigmoid(th - e[0]); g += e[1] - p; h -= p * (1 - p); }
            double step = g / Math.min(h, -1e-3);
            th = Mathx.clip(th - step, -4, 4);
            if (Math.abs(step) < 1e-4) break;
        }
        return th;
    }

    public Score score(int s) {
        Score r = new Score(); r.part = new double[Config.K + 2];
        double camSum = 0, behSum = 0, total = Mathx.logit(cfg.prior);
        double[] cp = new double[Config.K];
        for (SignalType ty : SignalType.values()) {
            int k = ty.ordinal();
            double v = cfg.useCaps ? Mathx.clip(raw[s][k], -cfg.capNeg[k], cfg.capPos[k]) : raw[s][k];
            cp[k] = v;
        }
        if (cfg.useCaps) { // 같은 계열(웹캠/행동)은 합산에도 상한: 상관된 신호의 중복 계산 억제
            double cam = 0, beh = 0;
            for (SignalType ty : SignalType.values()) {
                if (ty.group.equals("CAM")) cam += cp[ty.ordinal()];
                if (ty.group.equals("BEH")) beh += cp[ty.ordinal()];
            }
            if (cam > cfg.camGroupCap) scaleGroup(cp, "CAM", cfg.camGroupCap / cam);
            if (beh > cfg.behGroupCap) scaleGroup(cp, "BEH", cfg.behGroupCap / beh);
        }
        for (int k = 0; k < Config.K; k++) { r.part[k] = cp[k]; total += cp[k]; }
        if (cfg.useGlassesTrait && glasses[s] != null) {
            double g = glasses[s] ? Math.log(cfg.glassesP1 / cfg.glassesP0)
                                  : Math.log((1 - cfg.glassesP1) / (1 - cfg.glassesP0));
            r.part[Config.K] = g; total += g;
        }
        double it = cfg.useCaps ? Mathx.clip(itemRaw[s], -cfg.itemCapNeg, cfg.itemCapPos) : itemRaw[s];
        r.part[Config.K + 1] = it; total += it;
        r.llr = total; r.prob = Mathx.sigmoid(total);
        return r;
    }

    private static void scaleGroup(double[] cp, String g, double f) {
        for (SignalType ty : SignalType.values()) if (ty.group.equals(g)) cp[ty.ordinal()] *= f;
    }
}
