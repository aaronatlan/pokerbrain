package pokerbrain.bench;

import org.openjdk.jmh.annotations.*;
import pokerbrain.engine.HandEvaluator;
import pokerbrain.model.core.Card;
import pokerbrain.simulator.CardPrimitiveBridge;
import pokerbrain.simulator.FastHandEvaluator;
import pokerbrain.simulator.LookupTableCache;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.simulator.MonteCarloEngine;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.PushFoldSolver;
import pokerbrain.solver.RangeEquity;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Micro-benchmarks des chemins chauds : évaluation d'une main de 7 cartes (lisible et rapide),
 * Monte Carlo d'équité, équité contre une range et résolution push/fold.
 *
 *   mvn -Pbench verify
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@Fork(value = 1, jvmArgsAppend = "-Xmx2g")
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class EvaluatorBenchmark {

    private static final int HANDS = 1024;

    private int[] table;
    private FastHandEvaluator fast;
    private int[][] encoded;
    private int[][] indices;
    private List<List<Card>> readable;
    private MonteCarloEngine engine;
    private RangeEquity rangeEquity;
    private List<double[]> ranges;
    private List<Card> hero, flop;
    private PushFoldSolver solver;
    private int cursor;

    @Setup
    public void setup() {
        table = LookupTableCache.get();
        solver = new PushFoldSolver();
        fast = new FastHandEvaluator(table);
        engine = new MonteCarloEngine(table);
        rangeEquity = new RangeEquity(table, 7);
        ranges = List.of(PreflopEquity.load().topRange(0.2));
        Card[] deck = LookupTableGenerator.buildAllCards();
        Random rng = new Random(42);
        encoded = new int[HANDS][7];
        indices = new int[HANDS][7];
        readable = new ArrayList<>();
        for (int h = 0; h < HANDS; h++) {
            List<Card> cards = new ArrayList<>(Arrays.asList(deck));
            Collections.shuffle(cards, rng);
            List<Card> seven = cards.subList(0, 7);
            readable.add(new ArrayList<>(seven));
            for (int i = 0; i < 7; i++) {
                indices[h][i] = CardPrimitiveBridge.indexOf(seven.get(i));
                encoded[h][i] = CardPrimitiveBridge.encode(seven.get(i));
            }
        }
        hero = List.of(Card.fromString("Ah"), Card.fromString("Kh"));
        flop = List.of(Card.fromString("Qh"), Card.fromString("7c"), Card.fromString("2h"));
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.NANOSECONDS)
    public int fastEvaluate7() {
        int h = cursor++ & (HANDS - 1);
        return fast.evaluate7(encoded[h], indices[h]);
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.NANOSECONDS)
    public int subsetsEvaluate7() {
        return fast.evaluate7BySubsets(indices[cursor++ & (HANDS - 1)]);
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.NANOSECONDS)
    public Object readableEvaluate7() {
        return HandEvaluator.evaluateBestHand(readable.get(cursor++ & (HANDS - 1)));
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.MICROSECONDS)
    public double monteCarlo10kVsTwoRandom() {
        return engine.calculateEquity(hero, flop, 10_000, 2).equity();
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.MICROSECONDS)
    public double rangeEquity1kVsTop20() {
        return rangeEquity.equity(hero, flop, ranges, 1_000);
    }

    @Benchmark
    @OutputTimeUnit(TimeUnit.MILLISECONDS)
    public double pushFoldSolve10bb() {
        return solver.solve(10, 2000).exploitability();
    }
}
