package pokerbrain.analyser;

import pokerbrain.I18n;
import pokerbrain.bot.PotOddsCalculator;
import pokerbrain.bot.RangeMap;
import pokerbrain.bot.BotProfile;
import pokerbrain.bot.BotProfileFactory;
import pokerbrain.model.core.Card;
import pokerbrain.model.core.Rank;
import pokerbrain.model.game.*;
import pokerbrain.model.history.*;
import pokerbrain.simulator.MonteCarloEngine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/*
 * Analyse une main complète et produit un ActionAdvice pour chaque action du héros.
 *
 * Preflop : compare l'action jouée à ce que recommanderait un profil TAG à cette position.
 *   - Personne n'a relancé : range d'open du TAG.
 *   - Face à une relance : on relance (3-bet) les mains premium, on suit avec le reste
 *     de la range d'open, on se couche sinon.
 *
 * Postflop : équité Monte Carlo au moment de l'action, puis
 *   CAS 1, face à une mise :
 *     equity >= 65 %             -> RAISE pour value
 *     equity >= cote du pot      -> CALL
 *     sinon                      -> FOLD
 *   CAS 2, personne n'a misé :
 *     equity >= 65 %             -> BET pour value
 *     sinon                      -> CHECK
 *
 * Tout le contexte (board, pot, mise à payer, adversaires) vient de HandReplay :
 * l'analyse est la même pour une main de la session et pour une main relue du disque.
 */
public class HandAnalyser {
	private static final int MC_ITERATIONS = 10000;
	private static final double VALUE_THRESHOLD = 0.65;
	private static final double MEDIUM_THRESHOLD = 0.45;

	private final MonteCarloEngine engine;
	private final RangeMap tagBtnRange;
	private final RangeMap tagCoRange;
	private final RangeMap tagUtgRange;

	public HandAnalyser(int[] lookupTable) {
		this.engine = new MonteCarloEngine(lookupTable);
		BotProfile tagProfile = BotProfileFactory.createTightAggressive();
		this.tagBtnRange = tagProfile.getRangeFor(Position.BTN);
		this.tagCoRange = tagProfile.getRangeFor(Position.CO);
		this.tagUtgRange = tagProfile.getRangeFor(Position.UTG);
	}

	// Analyse toutes les actions du héros d'une main
	public List<ActionAdvice> analyse(Hand hand) {
		if (hand == null || hand.getActions().isEmpty() || hand.getHeroId() == null) {
			return Collections.emptyList();
		}
		String heroId = hand.getHeroId();
		Optional<PlayerState> heroState = hand.getInitialStates().stream()
			.filter(ps -> ps.getId().equals(heroId)).findFirst();
		if (heroState.isEmpty() || heroState.get().getHoleCards().size() != 2) {
			return Collections.emptyList();
		}
		PlayerState hero = heroState.get();
		HandReplay replay = new HandReplay(hand);

		List<ActionAdvice> advices = new ArrayList<>();
		List<Action> actions = hand.getActions();
		for (int i = 0; i < actions.size(); i++) {
			Action action = actions.get(i);
			if (!action.getPlayer().getId().equals(heroId)) continue;

			HandReplay.Context ctx = replay.contextAt(i);
			ActionAdvice advice = action.getRound() == BettingRound.PREFLOP
				? analysePreflopAction(i, action, hero, ctx)
				: analysePostflopAction(i, action, hero, ctx, hand.getBigBlind());
			if (advice != null) {
				advices.add(advice);
			}
		}
		return advices;
	}

	// Analyse preflop en comparant avec le profil TAG
	private ActionAdvice analysePreflopAction(int index, Action action, PlayerState hero,
											  HandReplay.Context ctx) {
		Card c1 = hero.getHoleCards().get(0);
		Card c2 = hero.getHoleCards().get(1);
		boolean suited = c1.getSuit() == c2.getSuit();
		Position pos = hero.getPosition();
		String handName = formatHand(c1, c2, suited);
		boolean facingRaise = ctx.raisesBefore() >= 1;

		ActionType openAction = getTagRange(pos).getAction(c1.getRank(), c2.getRank(), suited);
		ActionType tagRecommendation;
		if (!facingRaise) {
			tagRecommendation = openAction;
		} else if (isPremium(c1.getRank(), c2.getRank())) {
			tagRecommendation = ActionType.RAISE;
		} else if (openAction == ActionType.RAISE) {
			tagRecommendation = ActionType.CALL;
		} else {
			tagRecommendation = ActionType.FOLD;
		}
		// Sans mise à payer (BB qui a l'option), "FOLD" signifie "CHECK"
		boolean canCheck = !ctx.facingBet();
		if (canCheck && tagRecommendation != ActionType.RAISE) {
			tagRecommendation = ActionType.CHECK;
		}

		ActionType played = action.getType();
		ActionType normalized = switch (played) {
			case ALL_IN, BET -> ActionType.RAISE;
			default -> played;
		};

		String where = I18n.t(facingRaise ? "coach.whereFacingRaise" : "coach.where", handName, pos == null ? "?" : pos);
		ActionAdvice.Builder b = new ActionAdvice.Builder()
				.actionIndex(index)
				.playerName(hero.getName())
				.round(BettingRound.PREFLOP)
				.played(played)
				.playedAmount(action.getAmount())
				.recommended(tagRecommendation);

		if (normalized == tagRecommendation) {
			b.score(100).reasoning(I18n.t("coach.1", where));
		} else if (tagRecommendation == ActionType.RAISE && normalized == ActionType.CHECK) {
			b.score(60).reasoning(I18n.t("coach.2", where));
		} else if (tagRecommendation == ActionType.RAISE && normalized == ActionType.CALL) {
			b.score(60).reasoning(I18n.t("coach.3", where));
		} else if (tagRecommendation == ActionType.RAISE && normalized == ActionType.FOLD) {
			b.score(25).reasoning(I18n.t("coach.4", where));
		} else if (tagRecommendation == ActionType.CALL && normalized == ActionType.FOLD) {
			b.score(50).reasoning(I18n.t("coach.5", where));
		} else if (tagRecommendation == ActionType.CALL && normalized == ActionType.RAISE) {
			b.score(70).reasoning(I18n.t("coach.6", where));
		} else if (tagRecommendation == ActionType.FOLD && normalized == ActionType.CALL) {
			b.score(35).reasoning(I18n.t("coach.7", where));
		} else if ((tagRecommendation == ActionType.FOLD || tagRecommendation == ActionType.CHECK)
				&& normalized == ActionType.RAISE) {
			b.score(15).reasoning(I18n.t("coach.8", where));
		} else {
			b.score(80).reasoning(I18n.t("coach.9", where));
		}
		return b.build();
	}

	// Analyse postflop avec Monte Carlo et cote du pot
	private ActionAdvice analysePostflopAction(int index, Action action, PlayerState hero,
											   HandReplay.Context ctx, int bigBlind) {
		List<Card> board = ctx.board();
		if (board.size() < 3) return null;

		double equity;
		try {
			MonteCarloEngine.EquityResult result = engine.calculateEquity(
				hero.getHoleCards(), board, MC_ITERATIONS, Math.max(1, ctx.opponentsInHand()));
			equity = result.equity() / 100.0;
		} catch (RuntimeException e) {
			equity = 0.5;
		}

		ActionType played = action.getType();
		ActionAdvice.Builder builder = new ActionAdvice.Builder()
			.actionIndex(index)
			.playerName(hero.getName())
			.round(action.getRound())
			.played(played)
			.playedAmount(action.getAmount())
			.equity(equity);

		if (ctx.facingBet()) {
			int callAmount = Math.min(ctx.toCall(), ctx.stackBefore());
			// Un all-in qui ne dépasse pas la mise à payer est un call
			ActionType effective = (played == ActionType.ALL_IN && action.getAmount() <= ctx.toCall())
				? ActionType.CALL : played;
			boolean canRaise = ctx.stackBefore() > ctx.toCall();
			return analyseFacingBet(builder, effective, equity, ctx.potBefore(), callAmount, bigBlind, canRaise);
		}
		return analyseNoBet(builder, played, equity);
	}

	/**
	 * Le héros fait face à une mise : on compare l'équité à la cote du pot.
	 */
	private ActionAdvice analyseFacingBet(ActionAdvice.Builder builder, ActionType played,
										  double equity, int pot, int callAmount, int bigBlind,
										  boolean canRaise) {
		double breakEven = PotOddsCalculator.breakEvenEquity(pot, callAmount);
		double callEVinBB = PotOddsCalculator.callEV(equity, pot, callAmount) / Math.max(1, bigBlind);
		builder.potOdds(breakEven);

		String eqStr = String.format(pokerbrain.I18n.locale(), "%.0f%%", equity * 100);
		String beStr = String.format(pokerbrain.I18n.locale(), "%.0f%%", breakEven * 100);
		String evStr = String.format(pokerbrain.I18n.locale(), "%+.1f BB", callEVinBB);
		boolean aggressive = played == ActionType.RAISE || played == ActionType.ALL_IN;

		if (equity >= VALUE_THRESHOLD && !canRaise) {
			// Tapis trop court pour relancer : payer est la meilleure action possible
			builder.recommended(ActionType.CALL);
			if (played == ActionType.FOLD) {
				builder.score(5).reasoning(I18n.t("coach.10", eqStr, beStr, evStr));
			} else {
				builder.score(100).reasoning(I18n.t("coach.11", eqStr, beStr, evStr));
			}
		} else if (equity >= VALUE_THRESHOLD) {
			builder.recommended(ActionType.RAISE);
			if (aggressive) {
				builder.score(100).reasoning(I18n.t("coach.12", eqStr));
			} else if (played == ActionType.CALL) {
				builder.score(65).reasoning(I18n.t("coach.13", eqStr, beStr, evStr));
			} else {
				builder.score(5).reasoning(I18n.t("coach.14", eqStr, beStr, evStr));
			}
		} else if (equity >= breakEven) {
			builder.recommended(ActionType.CALL);
			if (played == ActionType.CALL) {
				builder.score(100).reasoning(I18n.t("coach.15", eqStr, beStr, evStr));
			} else if (aggressive) {
				builder.score(70).reasoning(I18n.t("coach.16", eqStr, evStr));
			} else {
				builder.score(20).reasoning(I18n.t("coach.17", eqStr, beStr, evStr));
			}
		} else {
			builder.recommended(ActionType.FOLD);
			if (played == ActionType.FOLD) {
				builder.score(100).reasoning(I18n.t("coach.18", eqStr, beStr, evStr));
			} else if (played == ActionType.CALL) {
				builder.score(30).reasoning(I18n.t("coach.19", eqStr, beStr, evStr));
			} else {
				builder.score(25).reasoning(I18n.t("coach.20", eqStr));
			}
		}
		return builder.build();
	}

	/**
	 * Personne n'a misé : check ou mise.
	 */
	private ActionAdvice analyseNoBet(ActionAdvice.Builder builder, ActionType played, double equity) {
		String eqStr = String.format(pokerbrain.I18n.locale(), "%.0f%%", equity * 100);
		boolean bet = played == ActionType.BET || played == ActionType.RAISE || played == ActionType.ALL_IN;

		if (equity >= VALUE_THRESHOLD) {
			builder.recommended(ActionType.BET);
			if (bet) {
				builder.score(100).reasoning(I18n.t("coach.21", eqStr));
			} else {
				builder.score(40).reasoning(I18n.t("coach.22", eqStr));
			}
		} else if (equity >= MEDIUM_THRESHOLD) {
			builder.recommended(ActionType.CHECK);
			if (played == ActionType.CHECK) {
				builder.score(90).reasoning(I18n.t("coach.23", eqStr));
			} else if (bet) {
				builder.score(70).reasoning(I18n.t("coach.24", eqStr));
			} else {
				builder.score(60).reasoning(I18n.t("coach.25", eqStr));
			}
		} else {
			builder.recommended(ActionType.CHECK);
			if (played == ActionType.CHECK) {
				builder.score(100).reasoning(I18n.t("coach.26", eqStr));
			} else if (bet) {
				builder.score(50).reasoning(I18n.t("coach.27", eqStr));
			} else {
				builder.score(60).reasoning(I18n.t("coach.28", eqStr));
			}
		}
		return builder.build();
	}

	// Range TAG de référence selon la position
	private RangeMap getTagRange(Position pos) {
		if (pos == null) return tagCoRange;
		switch (pos) {
			case BTN: case SB:
				return tagBtnRange;
			case CO: case HJ: case BB:
				return tagCoRange;
			default:
				return tagUtgRange;
		}
	}

	// Mains premium : JJ+, AK
	private static boolean isPremium(Rank r1, Rank r2) {
		int h = Math.max(r1.getValue(), r2.getValue());
		int l = Math.min(r1.getValue(), r2.getValue());
		return (h == l && h >= Rank.JACK.getValue())
			|| (h == Rank.ACE.getValue() && l == Rank.KING.getValue());
	}

	// "AKs", "QJo", "TT"
	private static String formatHand(Card c1, Card c2, boolean suited) {
		Card hi = c1.getRank().getValue() >= c2.getRank().getValue() ? c1 : c2;
		Card lo = hi == c1 ? c2 : c1;
		if (hi.getRank() == lo.getRank()) return "" + hi.getRank().getSymbol() + lo.getRank().getSymbol();
		return "" + hi.getRank().getSymbol() + lo.getRank().getSymbol() + (suited ? "s" : "o");
	}
}
