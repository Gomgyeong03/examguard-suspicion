package kr.examguard.suspicion;

final class Mathx {
    private Mathx() {}
    static double sigmoid(double x) { return 1.0 / (1.0 + Math.exp(-x)); }
    static double logit(double p) { return Math.log(p / (1 - p)); }
    static double clip(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    /** erfc 근사(Abramowitz–Stegun 7.1.26 계열, 오차 약 1e-7). */
    static double erfc(double x) {
        double z = Math.abs(x), t = 1.0 / (1.0 + 0.5 * z);
        double r = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
                + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
                + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? r : 2 - r;
    }
    static double phi(double z) { return 0.5 * erfc(-z / Math.sqrt(2)); }

    private static final double[] LOGPHI = new double[1601];
    static {
        for (int i = 0; i < LOGPHI.length; i++) LOGPHI[i] = Math.log(Math.max(1e-300, phi(-8 + i * 0.01)));
    }
    /** log Φ(z), 표 조회. */
    static double logPhi(double z) {
        if (z <= -8) return LOGPHI[0] + (z + 8) * 8; // 꼬리 근사
        if (z >= 8) return 0;
        double f = (z + 8) / 0.01; int i = (int) f; double a = f - i;
        return LOGPHI[i] * (1 - a) + LOGPHI[Math.min(i + 1, 1600)] * a;
    }
    static double logNormPdf(double x, double mu, double sd) {
        double z = (x - mu) / sd;
        return -0.5 * z * z - Math.log(sd * Math.sqrt(2 * Math.PI));
    }
}
