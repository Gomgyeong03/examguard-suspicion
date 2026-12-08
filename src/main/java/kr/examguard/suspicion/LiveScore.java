package kr.examguard.suspicion;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 웹캠 시연의 실시간 점수(응시자 1명). 우도비 공식과 p1·p0는 {@link ScoreEngine}·{@link SignalType}을 쓰되 시연용으로 다르게 한 점:
 * 신호별 점수는 0 아래로 내려가지 않고, 웹캠 행동이 반복되면 가중치를 곱하며, 상한이 더 높다.
 * 합성 실험(E1~E5)은 이 클래스를 쓰지 않는다. 모든 값은 실측 전 가정값이다.
 */
public final class LiveScore {
    public enum Signal {
        GAZE("고개 이탈(시선)", SignalType.GAZE.p1, SignalType.GAZE.p0, 4, true, "ScoreEngine.GAZE 값"),
        TOUCH("손-얼굴 접촉", SignalType.TEMPLE.p1, SignalType.TEMPLE.p0, 7, true, "ScoreEngine.TEMPLE 값, 상한 상향"),
        SEAT("자리 이탈(얼굴·어깨 없음)", 0.15, 0.02, 6, true, "가정값(미검증)"),
        MULTI("얼굴 2개 이상 감지", 0.08, 0.003, 6, true, "가정값(미검증)"),
        BLE("BLE 글래스 광고", SignalType.BLE.p1, SignalType.BLE.p0, 6, false, "ScoreEngine.BLE 값, 반복 가중 없음");

        final String label, note;
        final double p1, p0, cap;
        final boolean webcam;

        Signal(String label, double p1, double p0, double cap, boolean webcam, String note) {
            this.label = label; this.p1 = p1; this.p0 = p0; this.cap = cap; this.webcam = webcam; this.note = note;
        }
    }

    static final double PRIOR = 0.02, CAM_CAP = 11;
    /** 최근 5개 창 중 n번째 발생이면 ×(1+0.5(n-1)), 최대 ×2. */
    static final int REPEAT_WINDOWS = 5;
    static final double REPEAT_STEP = 0.5, REPEAT_MAX = 2;

    private record Event(String t, String label, double d) {}

    private final double[] raw = new double[Signal.values().length];
    private final List<Deque<Boolean>> history = new ArrayList<>();
    private final Deque<Event> events = new ArrayDeque<>();

    public LiveScore() {
        for (int i = 0; i < raw.length; i++) history.add(new ArrayDeque<>());
    }

    /** 창 하나를 반영한다. */
    public synchronized void window(Set<Signal> seen) {
        String now = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        for (Signal s : Signal.values()) {
            boolean x = seen.contains(s);
            Deque<Boolean> h = history.get(s.ordinal());
            h.addLast(x);
            if (h.size() > REPEAT_WINDOWS) h.removeFirst();
            long n = h.stream().filter(v -> v).count();
            double weight = x && s.webcam ? Math.min(REPEAT_MAX, 1 + REPEAT_STEP * (n - 1)) : 1;
            double d = ScoreEngine.llr(x ? 1 : 0, s.p1, s.p0) * weight;
            raw[s.ordinal()] = Mathx.clip(raw[s.ordinal()] + d, 0, s.cap);
            if (x && d > 0) {
                String label = s.label + (weight > 1 ? String.format(Locale.US, " (반복 ×%s)", weight == 2 ? "2" : "1.5") : "");
                events.addFirst(new Event(now, label, d));
                if (events.size() > 300) events.removeLast();
            }
        }
    }

    public synchronized void reset() {
        Arrays.fill(raw, 0);
        history.forEach(Deque::clear);
        events.clear();
    }

    /** 웹캠 계열 합산 상한까지 적용한 신호별 점수. */
    synchronized double[] parts() {
        double[] p = raw.clone();
        double cam = 0;
        for (Signal s : Signal.values()) if (s.webcam) cam += p[s.ordinal()];
        if (cam > CAM_CAP) for (Signal s : Signal.values()) if (s.webcam) p[s.ordinal()] *= CAM_CAP / cam;
        return p;
    }

    public synchronized double total() {
        return Mathx.logit(PRIOR) + Arrays.stream(parts()).sum();
    }

    /** 감독관 화면 범례와 같은 구간. */
    public static String band(double v) {
        return v > 6 ? "우선 확인" : v > 3 ? "확인 권장" : v > 0 ? "주의" : "정상 범위";
    }

    /** 시연 페이지용 전체 상태. */
    synchronized String stateJson() {
        double[] p = parts();
        StringJoiner sig = new StringJoiner(",", "[", "]");
        for (Signal s : Signal.values())
            sig.add(String.format(Locale.US, "{\"label\":\"%s\",\"value\":%.4f,\"raw\":%.4f,\"cap\":%.0f,\"p1\":%s,\"p0\":%s,\"note\":\"%s\"}",
                    s.label, p[s.ordinal()], raw[s.ordinal()], s.cap, s.p1, s.p0, s.note));
        StringJoiner ev = new StringJoiner(",", "[", "]");
        for (Event e : events) ev.add(String.format(Locale.US, "[\"%s\",\"%s\",%.4f]", e.t(), e.label(), e.d()));
        return String.format(Locale.US, "{\"total\":%.4f,\"band\":\"%s\",\"signals\":%s,\"events\":%s}", total(), band(total()), sig, ev);
    }

    /** 감독관 화면용: 좌석 번호(0부터), 점수, 구성, 최근 근거 12건. */
    synchronized String liveJson(int seat) {
        double[] p = parts();
        StringJoiner parts = new StringJoiner(",", "[", "]");
        for (Signal s : Signal.values()) parts.add(String.format(Locale.US, "[\"%s\",%.4f]", s.label, p[s.ordinal()]));
        StringJoiner ev = new StringJoiner(",", "[", "]");
        events.stream().limit(12).forEach(e -> ev.add(String.format(Locale.US, "[\"%s\",\"%s\",%.4f]", e.t(), e.label(), e.d())));
        return String.format(Locale.US, "{\"seat\":%d,\"total\":%.4f,\"parts\":%s,\"events\":%s}", seat, total(), parts, ev);
    }
}
