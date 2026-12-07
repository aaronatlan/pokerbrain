package pokerbrain.solver;

import pokerbrain.simulator.DeckPrimitive;
import pokerbrain.simulator.FastHandEvaluator;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Équité préflop all-in de chaque classe de main contre chaque autre (169 × 169),
 * et nombre de combinaisons compatibles entre deux classes (cartes bloquées).
 *
 * Le calcul complet prend quelques secondes ; le résultat est fourni dans
 * {@code /pokerbrain/solver/preflop_equity.csv} et rechargé instantanément.
 */
public final class PreflopEquity {

    public static final String RESOURCE = "/pokerbrain/solver/preflop_equity.csv";

    /** equity[i][j] = probabilité que la classe i batte j (égalité comptée 1/2). */
    private final double[][] equity;
    /** weight[i][j] = nombre de paires de combinaisons (i, j) sans carte commune. */
    private final int[][] weight;

    private PreflopEquity(double[][] equity) {
        this.equity = equity;
        this.weight = computeWeights();
    }

    public double equity(int i, int j) { return equity[i][j]; }

    /** Équité de chaque classe contre une main au hasard. */
    public double vsRandom(int i) {
        double num = 0, den = 0;
        for (int j = 0; j < HandClass.COUNT; j++) {
            num += weight[i][j] * equity[i][j];
            den += weight[i][j];
        }
        return num / den;
    }

    private volatile int[] ranking;

    /** Classes triées de la plus forte à la plus faible (équité contre une main au hasard). */
    public int[] ranking() {
        int[] r = ranking;
        if (r != null) return r;
        Integer[] order = new Integer[HandClass.COUNT];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(vsRandom(b), vsRandom(a)));
        r = new int[order.length];
        for (int i = 0; i < r.length; i++) r[i] = order[i];
        return ranking = r;
    }

    /**
     * Range des meilleures mains couvrant une fraction des 1326 combinaisons
     * (la dernière classe est prise partiellement). Poids par classe entre 0 et 1.
     */
    public double[] topRange(double fraction) {
        double[] w = new double[HandClass.COUNT];
        double target = Math.max(0, Math.min(1, fraction)) * 1326, taken = 0;
        for (int c : ranking()) {
            if (taken >= target) break;
            int n = HandClass.combos(c).length;
            double part = Math.min(1, (target - taken) / n);
            w[c] = part;
            taken += part * n;
        }
        return w;
    }
    public int weight(int i, int j)    { return weight[i][j]; }

    // ── Chargement ──────────────────────────────────────────────────────────

    private static volatile PreflopEquity cached;

    /** Table fournie avec l'application. */
    public static PreflopEquity load() {
        PreflopEquity c = cached;
        if (c != null) return c;
        try (InputStream in = PreflopEquity.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Ressource manquante : " + RESOURCE);
            cached = c = read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
            return c;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static PreflopEquity read(BufferedReader r) throws IOException {
        double[][] eq = new double[HandClass.COUNT][HandClass.COUNT];
        String line;
        int row = 0;
        while ((line = r.readLine()) != null) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] parts = line.split(",");
            if (parts.length != HandClass.COUNT + 1) throw new IOException("Ligne " + row + " : " + parts.length + " colonnes");
            int i = HandClass.fromLabel(parts[0]);
            for (int j = 0; j < HandClass.COUNT; j++) eq[i][j] = Double.parseDouble(parts[j + 1]);
            row++;
        }
        if (row != HandClass.COUNT) throw new IOException(row + " lignes au lieu de 169");
        return new PreflopEquity(eq);
    }

    public void write(Path out) throws IOException {
        StringBuilder sb = new StringBuilder("# Équité préflop all-in, ligne contre colonne (ordre de la grille 13x13)\n");
        for (int i = 0; i < HandClass.COUNT; i++) {
            sb.append(HandClass.label(i));
            for (int j = 0; j < HandClass.COUNT; j++) sb.append(String.format(Locale.ROOT, ",%.4f", equity[i][j]));
            sb.append('\n');
        }
        Files.createDirectories(out.getParent());
        Files.writeString(out, sb.toString());
    }

    // ── Calcul ──────────────────────────────────────────────────────────────

    /**
     * Monte Carlo : pour chaque couple de classes, on tire des combinaisons compatibles
     * et un board au hasard. Écart type ≈ 0,5 / √samples.
     */
    public static PreflopEquity compute(int[] lookupTable, int samples, long seed) {
        int n = HandClass.COUNT;
        double[][] eq = new double[n][n];
        IntStream.range(0, n).parallel().forEach(i -> {
            // FastHandEvaluator a des tampons internes : une instance par tâche
            FastHandEvaluator eval = new FastHandEvaluator(lookupTable);
            SplittableRandom rng = new SplittableRandom(seed * 7919 + i);
            int[] enc1 = new int[7], idx1 = new int[7], enc2 = new int[7], idx2 = new int[7];
            boolean[] used = new boolean[52];
            for (int j = i; j < n; j++) {
                int[][] ci = HandClass.combos(i), cj = HandClass.combos(j);
                double score = 0;
                int done = 0;
                while (done < samples) {
                    int[] a = ci[rng.nextInt(ci.length)];
                    int[] b = cj[rng.nextInt(cj.length)];
                    if (a[0] == b[0] || a[0] == b[1] || a[1] == b[0] || a[1] == b[1]) continue;
                    java.util.Arrays.fill(used, false);
                    used[a[0]] = used[a[1]] = used[b[0]] = used[b[1]] = true;
                    set(enc1, idx1, 0, a[0]); set(enc1, idx1, 1, a[1]);
                    set(enc2, idx2, 0, b[0]); set(enc2, idx2, 1, b[1]);
                    for (int k = 2; k < 7; ) {
                        int c = rng.nextInt(52);
                        if (used[c]) continue;
                        used[c] = true;
                        set(enc1, idx1, k, c);
                        set(enc2, idx2, k, c);
                        k++;
                    }
                    int v1 = eval.evaluate7(enc1, idx1), v2 = eval.evaluate7(enc2, idx2);
                    score += v1 > v2 ? 1 : v1 == v2 ? 0.5 : 0;
                    done++;
                }
                eq[i][j] = score / samples;
            }
        });
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < i; j++) eq[i][j] = 1 - eq[j][i];
        }
        // Une classe contre elle-même est symétrique : 1/2 exactement
        for (int i = 0; i < n; i++) eq[i][i] = 0.5;
        return new PreflopEquity(eq);
    }

    private static void set(int[] enc, int[] idx, int k, int card) {
        idx[k] = card;
        enc[k] = DeckPrimitive.ALL_ENCODED[card];
    }

    private static int[][] computeWeights() {
        int n = HandClass.COUNT;
        int[][] w = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int count = 0;
                for (int[] a : HandClass.combos(i)) {
                    for (int[] b : HandClass.combos(j)) {
                        if (a[0] != b[0] && a[0] != b[1] && a[1] != b[0] && a[1] != b[1]) count++;
                    }
                }
                w[i][j] = count;
            }
        }
        return w;
    }

    /** Génère la ressource : java ... pokerbrain.solver.PreflopEquity [samples] [fichier] */
    public static void main(String[] args) throws IOException {
        int samples = args.length > 0 ? Integer.parseInt(args[0]) : 40_000;
        Path out = Paths.get(args.length > 1 ? args[1] : "src/main/resources" + RESOURCE);
        long t = System.currentTimeMillis();
        PreflopEquity pe = compute(pokerbrain.simulator.LookupTableGenerator.generate(), samples, 2026);
        pe.write(out);
        System.out.printf("%s écrit en %d s (%d tirages par couple)%n", out, (System.currentTimeMillis() - t) / 1000, samples);
    }
}
