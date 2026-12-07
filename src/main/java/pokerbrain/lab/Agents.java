package pokerbrain.lab;

import pokerbrain.bot.Bot;
import pokerbrain.bot.BotProfile;
import pokerbrain.bot.BotProfileFactory;
import pokerbrain.simulator.MonteCarloEngine;

import java.util.List;

/** Agents disponibles par nom, pour l'arène et la ligne de commande. */
public final class Agents {

    private Agents() {}

    public static final List<String> NAMES = List.of("tag", "fish", "lag", "pushfold", "adaptive", "adaptive-static", "qbot", "maniac");

    public static Arena.AgentFactory byName(String kind, int[] lookupTable, int mcIterations) {
        String k = kind.toLowerCase();
        return switch (k) {
            case "tag"  -> profileBot(BotProfileFactory.createTightAggressive(), "TAG", lookupTable, mcIterations);
            case "fish" -> profileBot(BotProfileFactory.createCallingStation(), "Calling station", lookupTable, mcIterations);
            case "lag"  -> profileBot(BotProfileFactory.createLooseAggressive(), "LAG", lookupTable, mcIterations);
            case "adaptive" -> {
                Arena.AgentFactory tag = byName("tag", lookupTable, mcIterations);
                yield (id, seed) -> new AdaptiveAgent(id, tag.apply(id, seed), lookupTable, seed);
            }
            case "adaptive-static" -> {
                Arena.AgentFactory tag = byName("tag", lookupTable, mcIterations);
                yield (id, seed) -> new AdaptiveAgent(id, tag.apply(id, seed), lookupTable, seed, false);
            }
            case "pushfold" -> {
                Arena.AgentFactory tag = byName("tag", lookupTable, mcIterations);
                yield (id, seed) -> new PushFoldAgent(tag.apply(id, seed), seed ^ 0x5DEECE66DL);
            }
            case "qbot" -> {
                pokerbrain.learn.Mlp net = pokerbrain.learn.QAgent.bundledNetwork();
                yield (id, seed) -> new pokerbrain.learn.QAgent(id, net, lookupTable, seed, 0.0, null, "QBot");
            }
            case "maniac" -> (id, seed) -> new ManiacAgent();
            default -> throw new IllegalArgumentException("Agent inconnu : " + kind + " (disponibles : " + NAMES + ")");
        };
    }

    private static Arena.AgentFactory profileBot(BotProfile profile, String label, int[] table, int iterations) {
        return (id, seed) -> new BotAgent(new Bot(id, profile, new MonteCarloEngine(table), seed, iterations), label);
    }
}
