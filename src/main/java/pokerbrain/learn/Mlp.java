package pokerbrain.learn;

import java.io.*;
import java.util.Random;

/**
 * Perceptron multicouche minimal (couches denses + ReLU, sortie linéaire), en Java pur.
 *
 * Choix suivis (notes de 6.7960) : initialisation de Kaiming pour ReLU, Adam,
 * écrêtage de la norme globale du gradient, perte de Huber robuste aux gains extrêmes.
 * Entraînement par mini-lots : seules les sorties marquées par un masque reçoivent un gradient
 * (en apprentissage de Q, seule l'action jouée a une cible).
 *
 * Pas thread-safe pour l'entraînement ; {@link #predict} l'est (aucun état partagé modifié).
 */
public final class Mlp {

    private final int[] sizes;
    final double[][][] w;   // w[l][out][in]
    final double[][] b;     // b[l][out]

    // État d'Adam
    private final double[][][] mW, vW;
    private final double[][] mB, vB;
    private long step;

    public Mlp(long seed, int... sizes) {
        if (sizes.length < 2) throw new IllegalArgumentException("Au moins une couche");
        this.sizes = sizes.clone();
        int L = sizes.length - 1;
        w = new double[L][][]; b = new double[L][];
        mW = new double[L][][]; vW = new double[L][][]; mB = new double[L][]; vB = new double[L][];
        Random rng = new Random(seed);
        for (int l = 0; l < L; l++) {
            int in = sizes[l], out = sizes[l + 1];
            w[l] = new double[out][in]; b[l] = new double[out];
            mW[l] = new double[out][in]; vW[l] = new double[out][in]; mB[l] = new double[out]; vB[l] = new double[out];
            // Kaiming : variance 2 / fan_in pour les couches suivies d'une ReLU, 1 / fan_in pour la sortie
            double std = Math.sqrt((l < L - 1 ? 2.0 : 1.0) / in);
            for (int o = 0; o < out; o++) for (int i = 0; i < in; i++) w[l][o][i] = rng.nextGaussian() * std;
        }
    }

    public int inputSize()  { return sizes[0]; }
    public int outputSize() { return sizes[sizes.length - 1]; }

    public double[] predict(double[] x) {
        double[] a = x;
        for (int l = 0; l < w.length; l++) {
            double[] z = new double[w[l].length];
            for (int o = 0; o < z.length; o++) {
                double s = b[l][o];
                double[] row = w[l][o];
                for (int i = 0; i < a.length; i++) s += row[i] * a[i];
                z[o] = (l < w.length - 1) ? Math.max(0, s) : s;
            }
            a = z;
        }
        return a;
    }

    /** Statistiques d'un pas d'entraînement, pour le suivi. */
    public record StepStats(double loss, double gradNorm) {}

    /**
     * Un pas d'Adam sur un mini-lot.
     * @param x       entrées [n][in]
     * @param target  cibles [n][out] (seules les entrées où mask est vrai comptent)
     * @param mask    [n][out]
     */
    public StepStats trainStep(double[][] x, double[][] target, boolean[][] mask,
                               double lr, double huberDelta, double clipNorm, double weightDecay) {
        Gradients g = gradients(x, target, mask, huberDelta);
        double clip = (clipNorm > 0 && g.norm > clipNorm) ? clipNorm / g.norm : 1;
        adam(g.w, g.b, lr, clip, weightDecay);
        return new StepStats(g.loss, g.norm);
    }

    /** Perte moyenne (Huber sur les sorties masquées) et son gradient. */
    record Gradients(double[][][] w, double[][] b, double loss, double norm) {}

    Gradients gradients(double[][] x, double[][] target, boolean[][] mask, double huberDelta) {
        int L = w.length, n = x.length;
        double[][][] gW = new double[L][][];
        double[][] gB = new double[L][];
        for (int l = 0; l < L; l++) { gW[l] = new double[w[l].length][w[l][0].length]; gB[l] = new double[b[l].length]; }

        double loss = 0;
        int counted = 0;
        double[][] acts = new double[L + 1][];
        for (int s = 0; s < n; s++) {
            // Passe avant en gardant les activations
            acts[0] = x[s];
            for (int l = 0; l < L; l++) {
                double[] prev = acts[l];
                double[] z = new double[w[l].length];
                for (int o = 0; o < z.length; o++) {
                    double v = b[l][o];
                    for (int i = 0; i < prev.length; i++) v += w[l][o][i] * prev[i];
                    z[o] = (l < L - 1) ? Math.max(0, v) : v;
                }
                acts[l + 1] = z;
            }
            // Gradient de la perte de Huber sur les sorties masquées
            double[] delta = new double[outputSize()];
            for (int o = 0; o < delta.length; o++) {
                if (!mask[s][o]) continue;
                double e = acts[L][o] - target[s][o];
                double ae = Math.abs(e);
                loss += ae <= huberDelta ? 0.5 * e * e : huberDelta * (ae - 0.5 * huberDelta);
                delta[o] = ae <= huberDelta ? e : huberDelta * Math.signum(e);
                counted++;
            }
            // Rétropropagation
            for (int l = L - 1; l >= 0; l--) {
                double[] prev = acts[l];
                double[] next = l > 0 ? new double[prev.length] : null;
                for (int o = 0; o < delta.length; o++) {
                    double d = delta[o];
                    if (d == 0) continue;
                    gB[l][o] += d;
                    double[] row = w[l][o], grow = gW[l][o];
                    for (int i = 0; i < prev.length; i++) {
                        grow[i] += d * prev[i];
                        if (next != null) next[i] += d * row[i];
                    }
                }
                if (next != null) {
                    for (int i = 0; i < next.length; i++) if (prev[i] <= 0) next[i] = 0;   // dérivée de ReLU
                    delta = next;
                }
            }
        }
        double scale = 1.0 / Math.max(1, counted);
        double norm2 = 0;
        for (int l = 0; l < L; l++) {
            for (int o = 0; o < gW[l].length; o++) {
                gB[l][o] *= scale; norm2 += gB[l][o] * gB[l][o];
                for (int i = 0; i < gW[l][o].length; i++) { gW[l][o][i] *= scale; norm2 += gW[l][o][i] * gW[l][o][i]; }
            }
        }
        return new Gradients(gW, gB, loss * scale, Math.sqrt(norm2));
    }

    private void adam(double[][][] gW, double[][] gB, double lr, double clip, double wd) {
        final double b1 = 0.9, b2 = 0.999, eps = 1e-8;
        step++;
        double c1 = 1 - Math.pow(b1, step), c2 = 1 - Math.pow(b2, step);
        for (int l = 0; l < w.length; l++) {
            for (int o = 0; o < w[l].length; o++) {
                for (int i = 0; i < w[l][o].length; i++) {
                    double g = gW[l][o][i] * clip;
                    mW[l][o][i] = b1 * mW[l][o][i] + (1 - b1) * g;
                    vW[l][o][i] = b2 * vW[l][o][i] + (1 - b2) * g * g;
                    // AdamW : décroissance des poids découplée
                    w[l][o][i] -= lr * (mW[l][o][i] / c1 / (Math.sqrt(vW[l][o][i] / c2) + eps) + wd * w[l][o][i]);
                }
                double g = gB[l][o] * clip;
                mB[l][o] = b1 * mB[l][o] + (1 - b1) * g;
                vB[l][o] = b2 * vB[l][o] + (1 - b2) * g * g;
                b[l][o] -= lr * mB[l][o] / c1 / (Math.sqrt(vB[l][o] / c2) + eps);
            }
        }
    }

    // ── Copie et sauvegarde ─────────────────────────────────────────────────

    /** Copie des poids (sans l'état d'Adam), pour figer une version adverse en self-play. */
    public Mlp copy() {
        Mlp c = new Mlp(0, sizes);
        for (int l = 0; l < w.length; l++) {
            for (int o = 0; o < w[l].length; o++) c.w[l][o] = w[l][o].clone();
            c.b[l] = b[l].clone();
        }
        return c;
    }

    public void save(OutputStream out) throws IOException {
        DataOutputStream d = new DataOutputStream(new BufferedOutputStream(out));
        d.writeInt(0x504B4D4C);   // "PKML"
        d.writeInt(sizes.length);
        for (int s : sizes) d.writeInt(s);
        for (int l = 0; l < w.length; l++) {
            for (double[] row : w[l]) for (double v : row) d.writeFloat((float) v);
            for (double v : b[l]) d.writeFloat((float) v);
        }
        d.flush();
    }

    public static Mlp load(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(new BufferedInputStream(in));
        if (d.readInt() != 0x504B4D4C) throw new IOException("Fichier de poids invalide");
        int[] sizes = new int[d.readInt()];
        for (int i = 0; i < sizes.length; i++) sizes[i] = d.readInt();
        Mlp m = new Mlp(0, sizes);
        for (int l = 0; l < m.w.length; l++) {
            for (double[] row : m.w[l]) for (int i = 0; i < row.length; i++) row[i] = d.readFloat();
            for (int i = 0; i < m.b[l].length; i++) m.b[l][i] = d.readFloat();
        }
        return m;
    }
}
