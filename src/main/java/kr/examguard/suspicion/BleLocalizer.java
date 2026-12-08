package kr.examguard.suspicion;

import java.util.Arrays;

/**
 * 여러 PC가 본 RSSI로 "기기가 어느 좌석 근처인가"의 사후확률을 구한다(균등 사전, 로그거리 경로손실 + 가우시안 음영, 임계 이하는 검열 처리).
 * 좌석 단위 확정이 아니라 확률 분포를 점수에 반영하기 위한 것이다.
 */
public final class BleLocalizer {
    public final int rows, cols; public final double spacing;
    public final double p0dbm, nPath, sigma, thr;
    private final double[] x, y;
    private final int n;
    private static final double NEAR_PC = 7.0, CAND = 4.0;

    public BleLocalizer(int rows, int cols, double spacing, double p0dbm, double nPath, double sigma, double thr) {
        this.rows = rows; this.cols = cols; this.spacing = spacing;
        this.p0dbm = p0dbm; this.nPath = nPath; this.sigma = sigma; this.thr = thr;
        n = rows * cols; x = new double[n]; y = new double[n];
        for (int i = 0; i < n; i++) { x[i] = (i % cols) * spacing; y[i] = (i / cols) * spacing; }
    }
    public int size() { return n; }
    public double dist(int a, int b) { return Math.max(0.6, Math.hypot(x[a] - x[b], y[a] - y[b])); }
    public double mean(int seat, int pc) { return p0dbm - 10 * nPath * Math.log10(dist(seat, pc)); }

    /** 사후확률(희소: 후보 좌석 밖은 0). rssi[j]가 NaN이면 PC j는 못 본 것. 아무도 못 봤으면 null. */
    public double[] posterior(double[] rssi) {
        int best = -1; double bv = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) if (!Double.isNaN(rssi[j]) && rssi[j] > bv) { bv = rssi[j]; best = j; }
        if (best < 0) return null;
        int[] pcs = new int[n]; int m = 0;
        for (int j = 0; j < n; j++) if (dist(best, j) <= NEAR_PC) pcs[m++] = j;
        double[] ll = new double[n]; Arrays.fill(ll, Double.NEGATIVE_INFINITY);
        double mx = Double.NEGATIVE_INFINITY;
        for (int s = 0; s < n; s++) {
            if (dist(best, s) > CAND) continue;
            double l = 0;
            for (int q = 0; q < m; q++) {
                int j = pcs[q]; double mu = mean(s, j);
                l += Double.isNaN(rssi[j]) ? Mathx.logPhi((thr - mu) / sigma) : Mathx.logNormPdf(rssi[j], mu, sigma);
            }
            ll[s] = l; if (l > mx) mx = l;
        }
        double z = 0; double[] w = new double[n];
        for (int s = 0; s < n; s++) if (ll[s] > Double.NEGATIVE_INFINITY) { w[s] = Math.exp(ll[s] - mx); z += w[s]; }
        for (int s = 0; s < n; s++) w[s] /= z;
        return w;
    }
}
