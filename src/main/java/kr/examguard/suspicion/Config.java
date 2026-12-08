package kr.examguard.suspicion;

import java.util.Arrays;

/** 점수 엔진 설정. 기본값은 모두 검증 전 가정값이다. */
public final class Config {
    public static final int K = SignalType.values().length;
    public double[] p1 = new double[K], p0 = new double[K], capPos = new double[K], capNeg = new double[K];
    /** 안경테가 보이는 응시자에서 정상 p0에 곱하는 배수(안경 착용자는 안경을 더 자주 만진다). */
    public double[] p0GlassesMult = new double[K];
    public boolean[] enabled = new boolean[K];
    public double camGroupCap = 8, behGroupCap = 6;
    public double prior = 0.02;
    public boolean useCaps = true, useGlassesTrait = true, useItems = true, contextAdjust = true;
    public double glassesP1 = 0.95, glassesP0 = 0.30;
    public double itemF = 0.30, itemCapPos = 6, itemCapNeg = 3;

    public Config() {
        for (SignalType t : SignalType.values()) {
            int k = t.ordinal();
            p1[k] = t.p1; p0[k] = t.p0; capPos[k] = t.capPos; capNeg[k] = t.capNeg;
            p0GlassesMult[k] = 1; enabled[k] = true;
        }
        p0GlassesMult[SignalType.TEMPLE.ordinal()] = 4;
        p0GlassesMult[SignalType.GAZE.ordinal()] = 1.5;
        p0GlassesMult[SignalType.LED.ordinal()] = 3;
    }

    public Config copy() {
        Config c = new Config();
        c.p1 = p1.clone(); c.p0 = p0.clone(); c.capPos = capPos.clone(); c.capNeg = capNeg.clone();
        c.p0GlassesMult = p0GlassesMult.clone(); c.enabled = enabled.clone();
        c.camGroupCap = camGroupCap; c.behGroupCap = behGroupCap; c.prior = prior;
        c.useCaps = useCaps; c.useGlassesTrait = useGlassesTrait; c.useItems = useItems;
        c.contextAdjust = contextAdjust; c.glassesP1 = glassesP1; c.glassesP0 = glassesP0;
        c.itemF = itemF; c.itemCapPos = itemCapPos; c.itemCapNeg = itemCapNeg;
        return c;
    }

    public Config only(SignalType... on) {
        Config c = copy();
        Arrays.fill(c.enabled, false);
        for (SignalType t : on) c.enabled[t.ordinal()] = true;
        return c;
    }
}
