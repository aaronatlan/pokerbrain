package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.learn.Mlp;

import java.io.*;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class MlpTest {

    @Test
    void lossDecreasesOnFixedBatch() {
        Mlp m = new Mlp(1, 4, 16, 16, 3);
        Random r = new Random(2);
        double[][] x = new double[32][4], y = new double[32][3];
        boolean[][] mask = new boolean[32][3];
        for (int s = 0; s < 32; s++) {
            for (int i = 0; i < 4; i++) x[s][i] = r.nextGaussian();
            int a = r.nextInt(3);
            mask[s][a] = true;
            y[s][a] = Math.sin(x[s][0]) + x[s][1] * x[s][2] - a;
        }
        double first = m.trainStep(x, y, mask, 1e-3, 10, 0, 0).loss();
        double last = first;
        for (int t = 0; t < 3000; t++) last = m.trainStep(x, y, mask, 1e-3, 10, 0, 0).loss();
        // Doit pouvoir apprendre par cœur un petit lot (sinon il y a un bug)
        assertTrue(last < first * 0.02, first + " -> " + last);
    }

    @Test
    void gradientMatchesFiniteDifferences() throws Exception {
        Mlp m = new Mlp(3, 3, 5, 4, 2);
        double[][] x = {{0.3, -1.2, 0.7}, {-0.5, 0.4, 1.1}};
        double[][] y = {{0.5, -0.4}, {1.5, 0.2}};
        boolean[][] mask = {{true, false}, {true, true}};
        double delta = 0.3;   // petit : on teste aussi la partie linéaire de Huber
        java.lang.reflect.Method grads = Mlp.class.getDeclaredMethod("gradients",
            double[][].class, double[][].class, boolean[][].class, double.class);
        grads.setAccessible(true);
        Object g = grads.invoke(m, x, y, mask, delta);
        java.lang.reflect.Method gw = g.getClass().getDeclaredMethod("w");
        gw.setAccessible(true);
        double[][][] analytic = (double[][][]) gw.invoke(g);
        java.lang.reflect.Method lossM = g.getClass().getDeclaredMethod("loss");
        lossM.setAccessible(true);
        java.lang.reflect.Field fw = Mlp.class.getDeclaredField("w");
        fw.setAccessible(true);
        double[][][] w = (double[][][]) fw.get(m);
        double eps = 1e-6;
        for (int l = 0; l < w.length; l++) {
            for (int o = 0; o < w[l].length; o++) {
                for (int i = 0; i < w[l][o].length; i++) {
                    double orig = w[l][o][i];
                    w[l][o][i] = orig + eps;
                    double plus = (double) lossM.invoke(grads.invoke(m, x, y, mask, delta));
                    w[l][o][i] = orig - eps;
                    double minus = (double) lossM.invoke(grads.invoke(m, x, y, mask, delta));
                    w[l][o][i] = orig;
                    assertEquals((plus - minus) / (2 * eps), analytic[l][o][i], 1e-6, "w[" + l + "][" + o + "][" + i + "]");
                }
            }
        }
    }

    @Test
    void saveAndLoadKeepPredictions() throws IOException {
        Mlp m = new Mlp(5, 6, 8, 4);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.save(out);
        Mlp back = Mlp.load(new ByteArrayInputStream(out.toByteArray()));
        double[] x = {0.1, 0.2, -0.3, 0.4, 0.5, -0.6};
        assertArrayEquals(m.predict(x), back.predict(x), 1e-5);
    }
}
