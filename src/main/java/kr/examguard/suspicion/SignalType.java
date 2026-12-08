package kr.examguard.suspicion;

/** 시간 창(1분)마다 관측되는 신호 유형. 수치는 모두 "가정값"이며 검증 실험 후 교체해야 한다. */
public enum SignalType {
    BLE("BLE 글래스 광고 감지", 0.50, 0.010, 6.0, 3.0, "BLE"),
    TEMPLE("안경 다리 접촉", 0.10, 0.008, 5.0, 2.0, "CAM"),
    GAZE("장시간 시선 이탈", 0.20, 0.10, 4.0, 2.0, "CAM"),
    LED("촬영 표시등 의심", 0.03, 0.002, 4.0, 1.0, "CAM"),
    FOCUS("창 전환·복사 시도", 0.06, 0.03, 3.0, 1.0, "BEH");

    public final String label;
    /** 부정행위자(활동 중)에서 1분 창에 신호가 잡힐 확률(가정). */
    public final double p1;
    /** 정상 응시자에서 1분 창에 신호가 잡힐 확률(가정). */
    public final double p0;
    public final double capPos, capNeg;
    public final String group;

    SignalType(String label, double p1, double p0, double capPos, double capNeg, String group) {
        this.label = label; this.p1 = p1; this.p0 = p0;
        this.capPos = capPos; this.capNeg = capNeg; this.group = group;
    }
}
