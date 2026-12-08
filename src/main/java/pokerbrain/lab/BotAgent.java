package pokerbrain.lab;

import pokerbrain.bot.Bot;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.Player;

/** Adapte un {@link Bot} à l'interface {@link Agent}. */
public final class BotAgent implements Agent {

    private final Bot bot;
    private final String name;

    public BotAgent(Bot bot, String name) {
        this.bot = bot;
        this.name = name;
    }

    public Bot bot() {
        return bot;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Action decide(PokerGame game, Player me) {
        int opponents = (int) game.getPlayers().stream()
            .filter(p -> p != me && !p.isFolded() && !p.isOut())
            .count();
        return bot.decide(game.getCurrentRound(), me, game.getBoard(), game.getTotalPot(),
            game.getCurrentBetLevel(), game.getBigBlind(), game.getValidActions(), opponents,
            game.getMinRaiseTo());
    }
}
