package br.com.mapagoias.rota;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import java.util.zip.GZIPInputStream;

/**
 * Ruas e estradas de Goiás na memória, para o próprio servidor achar o caminho (sem Google e sem internet).
 * Arquivo: dados/ruas.bin, feito por dados/baixar-ruas.py a partir da Overture Maps / OpenStreetMap.
 * Escolhe o caminho mais rápido pela velocidade média de cada tipo de rua e respeita a mão de direção.
 */
public final class MalhaRuas {

    /** pontos: [lng, lat]. */
    public record Rota(List<double[]> pontos, int metros, int segundos) {}

    private static final double ESC = 1e5, MAX_KMH = 90;
    /** km/h médios por tipo; a ordem é a mesma do baixar-ruas.py. */
    private static final double[] KMH = {90, 80, 50, 44, 36, 30, 25, 15, 12, 18, 5};
    private static final double CELULA = 0.01, LONGE = 5000;   // rua mais perto: até 5 km do ponto

    private final int[] lat, lng;             // cruzamentos
    private final int[] de, para, geo;        // trechos; geo = onde começa a forma do trecho em `forma`
    private final byte[] tipo;                // 0-15 tipo, 16 = só ida, 32 = só volta
    private final float[] comp;               // metros
    private final int[] forma;                // pontos do meio: quantidade, lat, lng, lat, lng…
    private final int[] iniN, trechosN;       // trechos que saem de cada cruzamento
    private final int colunas, linhas;
    private final double oeste, sul;
    private final int[] iniC, trechosC;       // trechos em cada quadradinho do mapa

    public MalhaRuas(Path arquivo) throws IOException { this(Files.newInputStream(arquivo)); }

    MalhaRuas(InputStream entrada) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(entrada), 1 << 16))) {
            int n = num(in), y = 0, x = 0;
            lat = new int[n];
            lng = new int[n];
            for (int i = 0; i < n; i++) { lat[i] = y += zig(in); lng[i] = x += zig(in); }
            int m = num(in), a = 0, f = 0;
            de = new int[m];
            para = new int[m];
            geo = new int[m];
            tipo = new byte[m];
            comp = new float[m];
            int[] fm = new int[m * 6 + 16];
            for (int i = 0; i < m; i++) {
                de[i] = a += zig(in);
                para[i] = a + zig(in);
                tipo[i] = in.readByte();
                int k = num(in);
                if (f + 1 + k * 2 > fm.length) fm = Arrays.copyOf(fm, Math.max(fm.length * 2, f + 1 + k * 2));
                geo[i] = f;
                fm[f++] = k;
                y = lat[a];
                x = lng[a];
                double d = 0;
                for (int j = 0; j < k; j++) {
                    int y2 = y + zig(in), x2 = x + zig(in);
                    d += dist(y, x, y2, x2);
                    fm[f++] = y = y2;
                    fm[f++] = x = x2;
                }
                comp[i] = (float) (d + dist(y, x, lat[para[i]], lng[para[i]]));
            }
            forma = Arrays.copyOf(fm, f);
        }
        int n = lat.length, m = de.length;
        iniN = new int[n + 1];
        for (int i = 0; i < m; i++) { iniN[de[i] + 1]++; iniN[para[i] + 1]++; }
        for (int i = 0; i < n; i++) iniN[i + 1] += iniN[i];
        trechosN = new int[m * 2];
        int[] p = iniN.clone();
        for (int i = 0; i < m; i++) { trechosN[p[de[i]]++] = i; trechosN[p[para[i]]++] = i; }

        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) { x0 = Math.min(x0, lng[i]); x1 = Math.max(x1, lng[i]); y0 = Math.min(y0, lat[i]); y1 = Math.max(y1, lat[i]); }
        oeste = x0 / ESC - CELULA;
        sul = y0 / ESC - CELULA;
        colunas = (int) ((x1 / ESC - oeste) / CELULA) + 2;
        linhas = (int) ((y1 / ESC - sul) / CELULA) + 2;
        iniC = new int[colunas * linhas + 1];
        for (int i = 0; i < m; i++) for (int c : celulas(i)) iniC[c + 1]++;
        for (int i = 0; i < iniC.length - 1; i++) iniC[i + 1] += iniC[i];
        trechosC = new int[iniC[iniC.length - 1]];
        p = iniC.clone();
        for (int i = 0; i < m; i++) for (int c : celulas(i)) trechosC[p[c]++] = i;
    }

    private static int num(DataInputStream in) throws IOException {
        int v = 0, s = 0, b;
        do { b = in.readUnsignedByte(); v |= (b & 127) << s; s += 7; } while (b > 127);
        return v;
    }

    private static int zig(DataInputStream in) throws IOException { int v = num(in); return (v >>> 1) ^ -(v & 1); }

    private static double dist(double y1, double x1, double y2, double x2) {   // em 1e-5 grau; plano, basta para trechos curtos
        return Math.hypot((y2 - y1) / ESC * 111_195, (x2 - x1) / ESC * 111_195 * Math.cos(Math.toRadians((y1 + y2) / 2 / ESC)));
    }

    /** Forma completa do trecho, do começo ao fim: lat, lng, lat, lng… */
    private int[] linha(int t) {
        int k = forma[geo[t]];
        int[] l = new int[(k + 2) * 2];
        l[0] = lat[de[t]];
        l[1] = lng[de[t]];
        System.arraycopy(forma, geo[t] + 1, l, 2, k * 2);
        l[l.length - 2] = lat[para[t]];
        l[l.length - 1] = lng[para[t]];
        return l;
    }

    private int[] celulas(int t) {
        int[] l = linha(t);
        int a = colunas, b = linhas, c = 0, d = 0;
        for (int i = 0; i < l.length; i += 2) {
            int y = Math.clamp((int) ((l[i] / ESC - sul) / CELULA), 0, linhas - 1), x = Math.clamp((int) ((l[i + 1] / ESC - oeste) / CELULA), 0, colunas - 1);
            a = Math.min(a, x); c = Math.max(c, x); b = Math.min(b, y); d = Math.max(d, y);
        }
        int[] r = new int[(c - a + 1) * (d - b + 1)];
        int n = 0;
        for (int y = b; y <= d; y++) for (int x = a; x <= c; x++) r[n++] = y * colunas + x;
        return r;
    }

    /** Ponto da rua mais perto: trecho, pedaço da linha, posição e metros desde o começo do trecho. */
    private record Encaixe(int trecho, int pedaco, double y, double x, double andou, double longe) {}

    private Encaixe encaixa(double la, double ln) {
        int cx = (int) Math.floor((ln - oeste) / CELULA), cy = (int) Math.floor((la - sul) / CELULA);
        double py = la * ESC, px = ln * ESC, cos = Math.cos(Math.toRadians(la));
        Encaixe melhor = null;
        for (int raio = 0; raio <= 5; raio++) {
            for (int y = cy - raio; y <= cy + raio; y++) for (int x = cx - raio; x <= cx + raio; x++) {
                if (Math.max(Math.abs(y - cy), Math.abs(x - cx)) != raio || y < 0 || x < 0 || y >= linhas || x >= colunas) continue;
                int c = y * colunas + x;
                for (int i = iniC[c]; i < iniC[c + 1]; i++) {
                    int t = trechosC[i];
                    int[] l = linha(t);
                    double andou = 0;
                    for (int j = 0; j + 3 < l.length; j += 2) {
                        double dy = l[j + 2] - l[j], dx = (l[j + 3] - l[j + 1]) * cos, q = dy * dy + dx * dx;
                        double f = q == 0 ? 0 : Math.clamp(((py - l[j]) * dy + (px - l[j + 1]) * cos * dx) / q, 0, 1);
                        double yy = l[j] + f * (l[j + 2] - l[j]), xx = l[j + 1] + f * (l[j + 3] - l[j + 1]), d = dist(py, px, yy, xx), ped = dist(l[j], l[j + 1], l[j + 2], l[j + 3]);
                        if (melhor == null || d < melhor.longe) melhor = new Encaixe(t, j, yy, xx, andou + f * ped, d);
                        andou += ped;
                    }
                }
            }
            if (melhor != null && melhor.longe <= raio * CELULA * 100_000) break;   // nada fora deste quadrado pode estar mais perto
        }
        return melhor == null || melhor.longe > LONGE ? null : melhor;
    }

    private double seg(int t, double metros) { return metros * 3.6 / KMH[Math.min(tipo[t] & 15, KMH.length - 1)]; }

    private boolean vai(int t, boolean ida, boolean livre) { return livre || (tipo[t] & (ida ? 32 : 16)) == 0; }

    /** Caminho mais rápido, ou null quando não há rua por perto ou ligação entre os pontos. */
    public Rota rota(double deLat, double deLng, double ateLat, double ateLng) {
        Encaixe a = encaixa(deLat, deLng), b = encaixa(ateLat, ateLng);
        if (a == null || b == null) return null;
        Rota r = busca(a, b, false);
        if (r == null) r = busca(a, b, true);   // mão de direção errada no mapa não pode deixar sem caminho
        if (r == null) return null;
        var l = new ArrayList<double[]>(r.pontos.size() + 2);
        if (a.longe > 3 && a.longe <= 500) l.add(new double[]{deLng, deLat});
        l.addAll(r.pontos);
        if (b.longe > 3 && b.longe <= 500) l.add(new double[]{ateLng, ateLat});
        double tol = 4;
        List<double[]> s = simplifica(l, tol);
        while (s.size() > 4000) s = simplifica(l, tol *= 2);
        return new Rota(s, r.metros, r.segundos);
    }

    private record Passo(double f, int no) implements Comparable<Passo> {
        @Override public int compareTo(Passo o) { return Double.compare(f, o.f); }
    }

    private Rota busca(Encaixe a, Encaixe b, boolean livre) {
        int n = lat.length;
        float[] g = new float[n];
        Arrays.fill(g, Float.POSITIVE_INFINITY);
        int[] veio = new int[n];   // trecho por onde chegou (-1 = começo)
        var fila = new PriorityQueue<Passo>();
        int ta = a.trecho, tb = b.trecho;
        double melhor = Double.POSITIVE_INFINITY;
        int fim = -1;
        boolean direto = ta == tb && vai(ta, b.andou >= a.andou, livre);
        if (direto) melhor = seg(ta, Math.abs(b.andou - a.andou));
        if (vai(ta, true, livre)) abre(g, veio, fila, para[ta], seg(ta, comp[ta] - a.andou), -1, b);
        if (vai(ta, false, livre)) abre(g, veio, fila, de[ta], seg(ta, a.andou), -1, b);
        boolean[] pronto = new boolean[n];
        while (!fila.isEmpty()) {
            Passo p = fila.poll();
            if (p.f >= melhor) break;
            int u = p.no;
            if (pronto[u]) continue;
            pronto[u] = true;
            if (u == de[tb] && vai(tb, true, livre) && g[u] + seg(tb, b.andou) < melhor) { melhor = g[u] + seg(tb, b.andou); fim = u; direto = false; }
            if (u == para[tb] && vai(tb, false, livre) && g[u] + seg(tb, comp[tb] - b.andou) < melhor) { melhor = g[u] + seg(tb, comp[tb] - b.andou); fim = u; direto = false; }
            for (int i = iniN[u]; i < iniN[u + 1]; i++) {
                int t = trechosN[i];
                boolean ida = de[t] == u;
                if (!vai(t, ida, livre)) continue;
                abre(g, veio, fila, ida ? para[t] : de[t], g[u] + seg(t, comp[t]) + 1.5, t, b);   // 1,5 s por esquina: evita ziguezague
            }
        }
        if (fim < 0 && !direto) return null;
        var l = new ArrayList<double[]>();
        l.add(new double[]{a.x / ESC, a.y / ESC});
        if (direto) trecho(l, ta, a, b);
        else {
            var ts = new ArrayList<Integer>();
            int u = fim;
            while (veio[u] >= 0) { int t = veio[u]; ts.add(t); u = de[t] == u ? para[t] : de[t]; }
            Collections.reverse(ts);
            boolean idaA = para[ta] == u && vai(ta, true, livre) && (de[ta] != u || comp[ta] - a.andou <= a.andou);
            int[] la = linha(ta);
            if (idaA) for (int j = a.pedaco + 2; j < la.length; j += 2) junta(l, la[j], la[j + 1]);
            else for (int j = a.pedaco; j >= 0; j -= 2) junta(l, la[j], la[j + 1]);
            for (int t : ts) {
                int[] q = linha(t);
                if (de[t] == u) { for (int j = 2; j < q.length; j += 2) junta(l, q[j], q[j + 1]); u = para[t]; }
                else { for (int j = q.length - 4; j >= 0; j -= 2) junta(l, q[j], q[j + 1]); u = de[t]; }
            }
            int[] lb = linha(tb);
            boolean idaB = de[tb] == fim && vai(tb, true, livre) && (para[tb] != fim || b.andou <= comp[tb] - b.andou);
            if (idaB) for (int j = 2; j <= b.pedaco; j += 2) junta(l, lb[j], lb[j + 1]);
            else for (int j = lb.length - 4; j > b.pedaco; j -= 2) junta(l, lb[j], lb[j + 1]);
        }
        junta(l, b.y, b.x);
        double m = 0;
        for (int i = 1; i < l.size(); i++) m += dist(l.get(i - 1)[1] * ESC, l.get(i - 1)[0] * ESC, l.get(i)[1] * ESC, l.get(i)[0] * ESC);
        return new Rota(l, (int) Math.round(m), (int) Math.round(melhor));
    }

    private void trecho(List<double[]> l, int t, Encaixe a, Encaixe b) {
        int[] q = linha(t);
        if (b.andou >= a.andou) for (int j = a.pedaco + 2; j <= b.pedaco; j += 2) junta(l, q[j], q[j + 1]);
        else for (int j = a.pedaco; j > b.pedaco; j -= 2) junta(l, q[j], q[j + 1]);
    }

    private static void junta(List<double[]> l, double y, double x) { l.add(new double[]{x / ESC, y / ESC}); }

    private void abre(float[] g, int[] veio, PriorityQueue<Passo> fila, int no, double custo, int t, Encaixe b) {
        if (custo >= g[no]) return;
        g[no] = (float) custo;
        veio[no] = t;
        fila.add(new Passo(custo + dist(lat[no], lng[no], b.y, b.x) * 3.6 / MAX_KMH * .999, no));
    }

    /** Tira os pontos que não mudam o desenho (Douglas-Peucker), sem recursão. */
    static List<double[]> simplifica(List<double[]> l, double metros) {
        int n = l.size();
        if (n < 3) return l;
        boolean[] fica = new boolean[n];
        fica[0] = fica[n - 1] = true;
        var pilha = new java.util.ArrayDeque<int[]>();
        pilha.push(new int[]{0, n - 1});
        double ky = 111_195, kx = 111_195 * Math.cos(Math.toRadians(l.getFirst()[1]));
        while (!pilha.isEmpty()) {
            int[] p = pilha.pop();
            double[] a = l.get(p[0]), b = l.get(p[1]);
            double dx = (b[0] - a[0]) * kx, dy = (b[1] - a[1]) * ky, q = dx * dx + dy * dy, pior = metros;
            int k = -1;
            for (int i = p[0] + 1; i < p[1]; i++) {
                double x = (l.get(i)[0] - a[0]) * kx, y = (l.get(i)[1] - a[1]) * ky, f = q == 0 ? 0 : Math.clamp((x * dx + y * dy) / q, 0, 1), d = Math.hypot(x - f * dx, y - f * dy);
                if (d > pior) { pior = d; k = i; }
            }
            if (k > 0) { fica[k] = true; pilha.push(new int[]{p[0], k}); pilha.push(new int[]{k, p[1]}); }
        }
        var r = new ArrayList<double[]>();
        for (int i = 0; i < n; i++) if (fica[i]) r.add(l.get(i));
        return r;
    }

    public int cruzamentos() { return lat.length; }
}
