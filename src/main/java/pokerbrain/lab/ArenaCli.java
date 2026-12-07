package pokerbrain.lab;

import pokerbrain.simulator.LookupTableGenerator;

import java.util.ArrayList;
import java.util.List;

/**
 * Lance une arène depuis la ligne de commande.
 *
 *   mvn -q compile exec:java -Dexec.args="--players tag,fish,lag --hands 20000"
 *
 * Options : --players a,b,c  --hands N  --seed S  --stack BB  --iterations MC  --threads T  --no-duplicate
 */
public final class ArenaCli {

    public static void main(String[] args) {
        String players = "tag,fish,lag";
        int hands = 10_000, stack = 100, iterations = 2_000;
        int threads = Runtime.getRuntime().availableProcessors();
        long seed = 1;
        boolean duplicate = true;
        for (int i = 0; i < args.length; i++) {
            String v = i + 1 < args.length ? args[i + 1] : "";
            switch (args[i]) {
                case "--players"    -> { players = v; i++; }
                case "--hands"      -> { hands = Integer.parseInt(v); i++; }
                case "--seed"       -> { seed = Long.parseLong(v); i++; }
                case "--stack"      -> { stack = Integer.parseInt(v); i++; }
                case "--iterations" -> { iterations = Integer.parseInt(v); i++; }
                case "--threads"    -> { threads = Integer.parseInt(v); i++; }
                case "--no-duplicate" -> duplicate = false;
                case "--help", "-h" -> { usage(); return; }
                default -> { System.err.println("Option inconnue : " + args[i]); usage(); System.exit(2); }
            }
        }
        int[] table = LookupTableGenerator.generate();
        List<Arena.AgentFactory> seats = new ArrayList<>();
        for (String p : players.split(",")) seats.add(Agents.byName(p.trim(), table, iterations));

        long start = System.currentTimeMillis();
        List<Arena.SeatResult> results = new Arena(seats, 5, 10, stack).duplicate(duplicate).run(hands, seed, threads);
        System.out.printf("%d mains, tapis %d BB, %d s%n", hands, stack, (System.currentTimeMillis() - start) / 1000);
        results.forEach(System.out::println);
    }

    private static void usage() {
        System.out.println("Options : --players " + String.join(",", Agents.NAMES)
            + " --hands N --seed S --stack BB --iterations MC --threads T --no-duplicate");
    }
}
