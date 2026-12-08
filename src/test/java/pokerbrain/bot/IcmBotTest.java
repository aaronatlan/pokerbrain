package pokerbrain.bot;

import org.junit.jupiter.api.Test;
import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;
import pokerbrain.lab.TournamentLab;
import pokerbrain.model.core.Card;
import pokerbrain.model.core.Rank;
import pokerbrain.model.core.Suit;
import pokerbrain.model.game.*;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.solver.HandClass;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class IcmBotTest {

    @Test
    void prizesAtStakeRemoveTheGuaranteedPrize() {
        double[] payouts = {0.65, 0.35};
        assertArrayEquals(new double[] {0.65, 0.35}, IcmPlay.prizesAtStake(payouts, 3), 1e-12);
        assertArrayEquals(new double[] {0.30}, IcmPlay.prizesAtStake(payouts, 2), 1e-12);
        assertArrayEquals(new double[] {0.30, 0.10}, IcmPlay.prizesAtStake(new double[] {0.5, 0.3, 0.2}, 3), 1e-12);
    }

    /** Bulle à trois joueurs de 10 BB : le bouton fait tapis, la SB se couche, la BB doit décider. */
    private record Spot(PokerGame game, Tournament tournament, Player bb) {}

    private static Spot bubbleShove() {
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < 3; i++) players.add(new Player("p" + i, "Player " + (i + 1), 200));
        Tournament t = new Tournament(3, 20, 10);
        PokerGame g = new PokerGame(players, t.smallBlind(1), t.bigBlind(1));
        g.startNewHand();
        assertEquals(Position.BTN, g.getCurrentPlayer().getPosition());
        g.applyAction(ActionType.ALL_IN, g.getCurrentPlayer().getStack());
        assertEquals(Position.SB, g.getCurrentPlayer().getPosition());
        g.applyAction(ActionType.FOLD);
        Player bb = g.getCurrentPlayer();
        assertEquals(Position.BB, bb.getPosition());
        return new Spot(g, t, bb);
    }

    @Test
    void bubbleRaisesTheEquityNeededToCall() {
        Spot s = bubbleShove();
        double chips = IcmPlay.callSpot(s.game(), new IcmContext(s::game, s.tournament(), true), s.bb()).requiredEquity();
        double icm = IcmPlay.callSpot(s.game(), new IcmContext(s::game, s.tournament()), s.bb()).requiredEquity();
        // En jetons, c'est la cote du pot : 180 à payer pour un pot final de 410
        assertEquals(180 / 410.0, chips, 1e-9);
        assertTrue(icm > chips + 0.08, "ICM " + icm + " vs jetons " + chips);
    }

    @Test
    void icmBotFoldsAHandThatCallsInChips() {
        Spot s = bubbleShove();
        IcmContext icm = new IcmContext(s::game, s.tournament());
        IcmContext chips = new IcmContext(s::game, s.tournament(), true);
        double needIcm = IcmPlay.callSpot(s.game(), icm, s.bb()).requiredEquity();
        double needChips = IcmPlay.callSpot(s.game(), chips, s.bb()).requiredEquity();

        // Une main assez bonne pour payer en jetons, pas assez en ICM
        int chosen = -1;
        for (int c = 0; c < HandClass.COUNT && chosen < 0; c++) {
            double eq = IcmPlay.equityVsShove(c, 10);
            if (eq > needChips + 0.02 && eq < needIcm - 0.02) chosen = c;
        }
        assertTrue(chosen >= 0, "aucune main entre les deux seuils");
        int[] combo = HandClass.combos(chosen)[0];
        s.bb().receiveHoleCards(card(combo[0]), card(combo[1]));

        Bot bot = new Bot(s.bb().getId(), BotProfileFactory.createTightAggressive(), null, 7, 100);
        bot.setIcm(chips);
        assertNotEquals(ActionType.FOLD, decide(bot, s).getType(), HandClass.label(chosen));
        bot.setIcm(icm);
        assertEquals(ActionType.FOLD, decide(bot, s).getType(), HandClass.label(chosen));
    }

    private static Action decide(Bot bot, Spot s) {
        PokerGame g = s.game();
        return bot.decide(g.getCurrentRound(), s.bb(), g.getBoard(), g.getTotalPot(), g.getCurrentBetLevel(),
            g.getBigBlind(), g.getValidActions(), 1, g.getMinRaiseTo());
    }

    private static Card card(int index) {
        Rank rank = null;
        for (Rank r : Rank.values()) if (r.getValue() == index / 4 + 2) rank = r;
        return new Card(rank, Suit.values()[index % 4]);
    }

    @Test
    void icmBotsPlayCompleteSitAndGosWithoutIllegalActions() {
        int[] table = LookupTableGenerator.generate();
        TournamentLab.Outcome o = TournamentLab.play(table, 42, true, 20, 5, 100, 1);
        assertEquals(1.0, o.icmShare() + o.chipShare(), 1e-9, "le prize pool est entièrement réparti");
        assertTrue(o.hands() < 5000, "le tournoi doit finir");
        assertEquals(0, o.illegalActions());
    }
}
