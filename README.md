# PokerBrain

A Texas Hold'em trainer written in Java 21 and JavaFX. You play against bots, every hand is saved, and afterwards you can replay any hand step by step with a score and an explanation for each of your decisions, look at your long-run statistics and the leaks they reveal, or compute the equity of a hand against an exact hand or a range.

The interface is in French.

![Table](docs/screenshots/table.png)

## Features

**Play against bots.** One to seven opponents with three styles (tight-aggressive, calling station, loose-aggressive), driven by preflop range charts and Monte Carlo equity after the flop. Blinds are 5/10 with 1,000-chip stacks. Your live equity against the players still in the hand is shown while you decide.

**Full No-Limit rules.** Minimum raises, incomplete all-in raises that don't reopen the action, side pots with several all-ins, uncalled bets returned, the big blind option, heads-up blinds, a button that skips busted players, and the board run out automatically when nobody can bet anymore.

**Replay with coaching.** Every action of a past hand can be replayed with the board and the pot as they were at that moment. Each hero decision gets a score out of 100: preflop against a TAG range for the position, postflop by comparing Monte Carlo equity with the pot odds, with the expected value of a call in big blinds.

![Replay](docs/screenshots/replay.png)

**Statistics and leak detection.** VPIP, PFR, 3-bet, postflop aggression factor, WTSD, W$SD and BB/100 over all saved hands, with warnings when a number is outside the usual winning range (too many hands played, too passive after the flop, and so on).

**Equity calculator.** Hero hand against an exact hand (exhaustive enumeration of every possible board) or against a range written in standard notation such as `TT+, AQs+, AKo, 22-55, A2s-A5s, KXs` (Monte Carlo, about 60,000 deals in a fraction of a second).

![Equity calculator](docs/screenshots/equity-calculator.png)

## Getting started

You need Java 21 and Maven 3.8 or later. JavaFX is downloaded by Maven.

```bash
git clone https://github.com/aaronatlan/pokerbrain.git
cd pokerbrain
mvn javafx:run
```

To print debug logs (engine, parser, history):

```bash
mvn javafx:run -Dpokerbrain.debug=true
```

To run the tests:

```bash
mvn test
```

Hands are saved as plain text in `~/.pokerbrain/history/`, one file per day. The format is human-readable and is read back by the parser, which skips a corrupted hand with a warning instead of rejecting the whole file.

## How it works

**Game engine** (`engine/`). `PokerGame` runs a hand from the blinds to the showdown. `BettingRoundManager` decides who must still act and which actions are legal, `PotManager` builds the main pot and the side pots from each player's contribution, and `HandEvaluator` ranks the best five-card hand out of seven.

**Fast evaluation** (`simulator/`). For Monte Carlo the cards are encoded as integers (a prime per rank, a bit per rank, suit bits) and every five-card hand is ranked once in a 2,598,960-entry lookup table, built in the background in about a second when the app starts. Seven-card hands are then evaluated from that table, with a separate path for flushes. A test checks that this evaluator and the readable one in `engine/` agree on 30,000 random pairs of hands.

**Bots** (`bot/`). A bot profile is a set of preflop ranges per position, loaded from the CSV files in `src/main/resources/pokerbrain/bot/ranges/`, plus postflop parameters (aggression, c-bet frequency and size, bluff frequency, how often it folds to a raise). Every decision goes through one function that only returns legal actions: a raise is never below the minimum, and a short stack that wants to call goes all-in.

**Analysis** (`analyser/`, `model/history/`). A saved hand only stores the actions, so `HandReplay` rebuilds the situation before each action (board, pot, amount to call, stack, opponents left, number of raises) from the recorded hand alone. Both the coaching and the statistics read from it, which keeps them consistent with each other.

## Project layout

```
src/main/java/pokerbrain/
  engine/       rules, betting rounds, pots, hand ranking, exact and range equity
  simulator/    integer card encoding, lookup table, Monte Carlo
  bot/          bot profiles, range charts, decisions
  analyser/     per-action coaching, statistics, leak detection
  model/        cards, players, actions, recorded hands
  parser/       hand history writer, parser and storage
  ui/           JavaFX controllers and views
src/main/resources/pokerbrain/
  ui/fxml/      screens
  bot/ranges/   preflop ranges
src/test/java/  75 tests
```

The tests cover hand ranking, betting rules and side pots (including random all-in scenarios that check chip conservation), whole games played bot against bot on the real engine, statistics, the coaching logic, range parsing and the hand history format.
