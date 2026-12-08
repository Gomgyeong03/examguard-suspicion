package kr.examguard.suspicion;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;

/** 합성 시험 1회분 결과로 감독관 확인 화면(단일 HTML)을 만든다. 사용: Dashboard <출력 html> [seed] */
public final class Dashboard {
    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String out = a.length > 0 ? a[0] : "supervisor_dashboard.html";
        long seed = a.length > 1 ? Long.parseLong(a[1]) : 1007;
        Simulation.SimParams sp = new Simulation.SimParams();
        Simulation.Obs o = Simulation.generate(seed, sp);
        int[] snaps = new int[18]; for (int i = 0; i < 18; i++) snaps[i] = 5 * i + 4;
        snaps[17] = 89;
        ScoreEngine[] h = new ScoreEngine[1];
        double[][][] parts = new double[snaps.length][Simulation.N][];
        double[][] llr = Simulation.run(o, new Config(), snaps, h, parts);

        StringBuilder j = new StringBuilder();
        j.append("{\"rows\":").append(Simulation.ROWS).append(",\"cols\":").append(Simulation.COLS)
         .append(",\"snaps\":").append(Arrays.toString(snaps)).append(",\"types\":[");
        for (SignalType t : SignalType.values()) j.append("\"").append(t.label).append("\",");
        j.append("\"안경테 관측(정적)\",\"고난도 문항 초과 정답\"],\"keys\":[");
        for (SignalType t : SignalType.values()) j.append("\"").append(t.name()).append("\",");
        j.append("\"GLASSES\",\"ITEM\"],\"students\":[");
        Map<Integer, List<ScoreEngine.Evidence>> ev = new HashMap<>();
        for (ScoreEngine.Evidence e : h[0].evidence) ev.computeIfAbsent(e.student(), k -> new ArrayList<>()).add(e);
        for (int s = 0; s < Simulation.N; s++) {
            if (s > 0) j.append(",");
            j.append("{\"id\":").append(1000 + s).append(",\"seat\":[").append(s / Simulation.COLS).append(",").append(s % Simulation.COLS)
             .append("],\"cheat\":").append(o.cheater[s]).append(",\"wear\":").append(o.wearer[s]).append(",\"llr\":[");
            for (int k = 0; k < snaps.length; k++) j.append(k > 0 ? "," : "").append(String.format(Locale.US, "%.2f", llr[k][s]));
            j.append("],\"parts\":[");
            for (int k = 0; k < snaps.length; k++) {
                j.append(k > 0 ? "," : "").append("[");
                for (int q = 0; q < parts[k][s].length; q++) j.append(q > 0 ? "," : "").append(String.format(Locale.US, "%.2f", parts[k][s][q]));
                j.append("]");
            }
            j.append("],\"ev\":[");
            List<ScoreEngine.Evidence> l = ev.getOrDefault(s, List.of());
            l = new ArrayList<>(l); l.sort((x, y) -> Double.compare(y.delta(), x.delta()));
            Map<String, Integer> per = new HashMap<>(); List<ScoreEngine.Evidence> keep = new ArrayList<>();
            for (ScoreEngine.Evidence q : l) if (per.merge(q.kind(), 1, Integer::sum) <= 12) keep.add(q); // 유형별 최대 12건
            l = keep;
            l.sort(Comparator.comparingInt(ScoreEngine.Evidence::t));
            for (int q = 0; q < l.size(); q++) {
                ScoreEngine.Evidence e = l.get(q);
                j.append(q > 0 ? "," : "").append(String.format(Locale.US, "[%d,\"%s\",%.2f,%.2f]", e.t(), e.kind(), e.x(), e.delta()));
            }
            j.append("]}");
        }
        j.append("],");

        // 유출 사진 추적 데모: 최종 점수 1위 부정행위자(없으면 아무나)의 코드로 만든 사진을 복호
        int target = -1; double best = -1e9;
        for (int s = 0; s < Simulation.N; s++) if (o.cheater[s] && llr[17][s] > best) { best = llr[17][s]; target = s; }
        int nLines = 20, item = 3, shift = 2; double r = 0.6; long ts = 4242;
        Random rnd = new Random(99);
        BufferedImage page = Watermark.render(ts, nLines, Watermark.shiftsFor(target, item, nLines, shift));
        BufferedImage cam = Watermark.capture(page, new Watermark.Camera(r, 0.6, 4, 0.6f), rnd);
        double[] e = Watermark.readShifts(cam, ts, nLines, 0, nLines, r * 1.012);
        double[][] cand = new double[Simulation.N][];
        int m = nLines; double[] u = new double[m]; double e2 = 0;
        for (int i = 0; i < m; i++) { u[i] = Mathx.clip(e[i] / shift, -1.5, 1.5); e2 += u[i] * u[i]; }
        double rms = Math.sqrt(e2 / m);
        List<double[]> list = new ArrayList<>();
        for (int s = 0; s < Simulation.N; s++) {
            double[] c = new double[m]; for (int i = 0; i < m; i++) c[i] = Watermark.bit(s, item, i) == 1 ? 1 : -1;
            double[] ct = Watermark.detrend(c); double dot = 0, nn = 0;
            for (int i = 0; i < m; i++) { dot += ct[i] * u[i]; nn += ct[i] * ct[i]; }
            list.add(new double[]{s, dot / (Math.sqrt(nn) * rms)});
        }
        list.sort((x, y) -> Double.compare(y[1], x[1]));
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); ImageIO.write(cam, "png", bo);
        j.append("\"leak\":{\"img\":\"data:image/png;base64,").append(Base64.getEncoder().encodeToString(bo.toByteArray()))
         .append("\",\"lines\":").append(nLines).append(",\"scale\":").append(r).append(",\"shift\":").append(shift)
         .append(",\"cand\":[");
        for (int q = 0; q < 3; q++) j.append(q > 0 ? "," : "").append(String.format(Locale.US, "{\"s\":%d,\"z\":%.2f}", (int) list.get(q)[0], list.get(q)[1]));
        j.append("]},\"seed\":").append(seed).append("}");

        String tpl = new String(Dashboard.class.getResourceAsStream("/dashboard.html").readAllBytes(), "UTF-8");
        Files.writeString(Paths.get(out), tpl.replace("__DATA__", j.toString()));
        System.out.println("wrote " + out + " (target cheater=" + (1000 + target) + ", decoded=" + (1000 + (int) list.get(0)[0]) + ", z=" + String.format("%.2f", list.get(0)[1]) + ")");
    }
}
