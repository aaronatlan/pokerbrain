# PokerBrain

A Texas Hold'em trainer written in Java 21 and JavaFX, with a research lab on top of it. You play cash games or sit-and-go tournaments against bots, every hand is saved, and afterwards you can replay any hand step by step with a score and an explanation for each of your decisions, follow your results and leaks over time, or compute the equity of a hand against a range. Behind the app, a headless arena runs millions of hands between agents to evaluate them: a push/fold equilibrium solved by CFR+ in chips or under ICM, an opponent-modeling agent, and a neural network trained by self-play.

The interface is in English or French (Settings).

![Table](docs/screenshots/table.png)

## Features

**Play against bots.** One to seven opponents with three styles (tight-aggressive, calling station, loose-aggressive), driven by preflop range charts and Monte Carlo equity after the flop. In a cash game blinds are 5/10 with 100 big blinds; your live equity against the players still in the hand is shown while you decide.

**Sit-and-go tournaments.** Everyone starts with the same stack, blinds rise every few hands, and the top places share the prize pool. The top bar shows the level, the players left and your current share of the prize pool under the Independent Chip Model, so you can see what a chip is really worth near the bubble. The bots play tournaments under ICM too: they shove and call short-stacked with the ICM push/fold equilibrium of the actual table, and call a big bet only with the equity the prize-pool payoffs require. Against the same bots playing in chips, they win about 2 points more of the prize pool each ([measurement](docs/experiments.md#icm-bots-in-sit-and-gos)).

![Tournament](docs/screenshots/tournament.png)

**Full No-Limit rules.** Minimum raises, incomplete all-in raises that don't reopen the action, side pots with several all-ins, uncalled bets returned, the big blind option, heads-up blinds, a button that skips busted players, and the board run out automatically when nobody can bet anymore.

**Replay with coaching.** Every action of a past hand can be replayed with the board and the pot as they were at that moment. Each hero decision gets a score out of 100: preflop against a TAG range for the position, postflop by comparing Monte Carlo equity with the pot odds, with the expected value of a call in big blinds.

![Replay](docs/screenshots/replay.png)

**Statistics and leak detection.** VPIP, PFR, 3-bet, postflop aggression factor, WTSD, W$SD and BB/100 over all saved hands, with warnings when a number is outside the usual winning range. The results curve is split between hands that went to showdown and hands that did not, the win rate comes with a 95 % confidence interval, and results are broken down by position.

![Statistics](docs/screenshots/statistics.png)

**Your own online hands.** PokerStars hand histories (No-Limit Hold'em, cash games and tournaments) can be imported and go through the same statistics, leak detection and replay. Everything can be exported as two tidy CSV tables, one row per hand and one row per action, ready for pandas, R or DuckDB.

**Push/fold solver and quiz.** The heads-up push/fold equilibrium for any stack from 1 to 25 big blinds, shown as two 13×13 charts, and a quiz that deals random spots and scores each answer by the expected value it loses against the equilibrium.

![Push/fold solver](docs/screenshots/pushfold-quiz.png)

**ICM push/fold.** The same spot at a tournament table: enter every stack and the payouts, and each outcome is valued as a share of the prize pool instead of chips. On a three-way bubble with 10 big blinds each and a 65/35 payout, the big blind calls 18 % of hands instead of 37 % in chips, and the small blind shoves 80 % instead of 58 % because it knows the call is tight.

![ICM push/fold](docs/screenshots/pushfold-icm.png)

**Settings.** Language, starting stacks, tournament level length, bot speed and the live equity display, saved in `~/.pokerbrain/settings.properties`.

**Equity calculator.** Hero hand against an exact hand (exhaustive enumeration of every possible board) or against a range written in standard notation such as `TT+, AQs+, AKo, 22-55, A2s-A5s, KXs` (Monte Carlo).

## Getting started

Installers for macOS, Windows and Linux are attached to each [release](https://github.com/aaronatlan/pokerbrain/releases); they include their own Java runtime.

To build from source you need Java 21 and Maven 3.8 or later. JavaFX is downloaded by Maven.

```bash
git clone https://github.com/aaronatlan/pokerbrain.git
cd pokerbrain
mvn javafx:run
```

Other commands:

```bash
mvn test                                    # 119 tests
mvn verify                                  # tests and coverage report in target/site/jacoco
mvn -Pbench verify                          # JMH benchmarks
mvn javafx:jlink                            # self-contained runtime image in target/pokerbrain
mvn javafx:run -Dpokerbrain.debug=true      # debug logs
```

Hands are saved as plain text in `~/.pokerbrain/history/`, one file per day. The format is human-readable and is read back by the parser, which skips a corrupted hand with a warning instead of rejecting the whole file.

## The lab

The lab runs agents against each other on the real game engine, without the interface. Results are in big blinds per 100 hands with a 95 % confidence interval, over **duplicate** deals: each deal is replayed with the agents rotated by one seat, so luck largely cancels out.

```bash
mvn -q compile exec:java -Dexec.args="--players qbot,adaptive,tag,fish --hands 40000"
```

Available agents: `tag`, `fish` (calling station), `lag`, `pushfold`, `adaptive`, `adaptive-static`, `qbot`, `maniac`.

| Agent | What it does |
|---|---|
| `pushfold` | Plays the heads-up push/fold Nash equilibrium (CFR+ over the 169 hand classes, card removal included). Exploitability below 0.01 mBB per hand. |
| `adaptive` | Models each opponent from public actions only (VPIP, PFR, fold to a bet, aggression, smoothed towards a prior), estimates their ranges, and adjusts value bets, bluffs and calls to them. |
| `qbot` | A 20 → 64 → 64 → 5 network trained by self-play with Deep Monte Carlo, in pure Java: AdamW, Huber loss, ε-greedy exploration, a pool of fixed agents and frozen copies of itself. |
| `maniac` | Bets the pot at every decision. A baseline that shows how much blind aggression earns. |

Selected results (40,000 duplicate hands, heads-up, 100 big blinds; full tables and methodology in [docs/experiments.md](docs/experiments.md)):

| | vs TAG | vs calling station | vs LAG |
|---|---|---|---|
| Adaptive | +67 ± 7 | +133 ± 11 | +118 ± 12 |
| QBot | +137 ± 14 | +253 ± 19 | +225 ± 22 |
| Maniac | −543 ± 39 | −663 ± 40 | −799 ± 45 |

The experiments document also covers what went wrong along the way: the first trained model beat its training opponents by a wide margin and lost to one it had never met, which the second run fixed by widening the pool and selecting on the worst opponent instead of the average.

![Training curves](docs/screenshots/qbot-training.png)

To retrain the network (about an hour on a laptop):

```bash
mvn -q compile exec:java -Dexec.mainClass=pokerbrain.learn.Trainer -Dexec.args="--iterations 60 --hands 40000"
```

To simulate hands and save them to the history, or export them to CSV:

```bash
mvn -q compile exec:java -Dexec.mainClass=pokerbrain.lab.HandSimulator \
    -Dexec.args="--hero qbot --opponents tag,fish,lag --hands 2000 --export sim"
```

## How it works

**Game engine** (`engine/`). `PokerGame` runs a hand from the blinds to the showdown. `BettingRoundManager` decides who must still act and which actions are legal, `PotManager` builds the main pot and the side pots from each player's contribution, and `HandEvaluator` ranks the best five-card hand out of seven.

**Fast evaluation** (`simulator/`). Every five-card hand is ranked once in a 2,598,960-entry lookup table, cached on disk with a checksum. Two smaller tables are derived from it so that a seven-card hand is ranked in a single lookup: with seven cards a flush rules out quads and full houses, so a flush is ranked by the mask of its suited ranks alone, and any other hand by the multiset of its seven ranks (49,205 of them, in a hash table). This takes 10 ns per hand, against 63 ns for the best of the 21 five-card subsets and 5 µs for the readable evaluator; Monte Carlo equity got 4.2 times faster.

**Solver** (`solver/`). A 169×169 preflop equity matrix computed by Monte Carlo (100,000 deals per pair, shipped as a resource), the CFR+ push/fold solver, and a fast range-against-range equity estimator. The solver takes the payoff of each outcome as input, so the same code solves the chip game and the tournament game: `Icm` computes the Malmuth-Harville prize equities exactly by dynamic programming over the subsets of finished players, and each player then minimizes regret on their own prize equity (the tournament game is not zero-sum, so convergence is checked by how much a best response would gain, which falls below 10⁻⁵ % of the prize pool).

**Learning** (`learn/`). A small multilayer perceptron with backpropagation, AdamW and save/load, checked against finite differences. Features, the discrete action set and the self-play trainer.

**Bots** (`bot/`). A bot profile is a set of preflop ranges per position, loaded from the CSV files in `src/main/resources/pokerbrain/bot/ranges/`, plus postflop parameters. Every decision goes through one function that only returns legal actions. In a tournament, `IcmPlay` takes over the decisions that risk the stack (push/fold, calling a shove or a big bet) and values them in prize-pool share.

**Analysis** (`analyser/`, `model/history/`). A saved hand only stores the actions, so `HandReplay` rebuilds the situation before each action (board, pot, amount to call, stack, opponents left, number of raises) from the recorded hand alone. The coaching, the statistics and the results analysis all read from it.

**Interface** (`ui/`, `I18n`, `Settings`). JavaFX screens described in FXML, with every text in `messages_en.properties` and `messages_fr.properties`; a test checks that both files have the same keys and the same format arguments, and that every key used in the code exists.

**Data** (`parser/`). The hand history writer and parser, a per-file cache so that only changed files are parsed again, the PokerStars importer (which checks that chips balance to the rake and skips hands it cannot represent), and the CSV export.

## Project layout

```
src/main/java/pokerbrain/
  engine/       rules, betting rounds, pots, hand ranking, exact and range equity, tournaments
  simulator/    lookup tables and their disk cache, Monte Carlo
  solver/       preflop equity matrix, push/fold CFR+ solver (chips and ICM) and quiz, ICM, range equity
  lab/          headless arena, agents, hand simulator
  learn/        neural network, features, Deep Monte Carlo trainer
  bot/          bot profiles, range charts, decisions
  analyser/     per-action coaching, statistics, results by position, leak detection
  model/        cards, players, actions, recorded hands
  parser/       hand history format, history storage, PokerStars import, CSV export
  ui/           JavaFX controllers and views
src/jmh/java/   JMH benchmarks (mvn -Pbench verify)
src/test/java/  119 tests
docs/           experiments, training logs, screenshots
```

The tests cover hand ranking (the fast evaluator is checked against the readable one and against subset enumeration on a million hands), betting rules and side pots, whole games played bot against bot with chip conservation, the solver's equilibrium and per-hand values, ICM against a brute-force enumeration of finishing orders and the bubble effect on the push/fold ranges, complete sit-and-go tournaments played to the last player, the ICM bots folding on the bubble a hand they would call in chips, the arena, the opponent model, the neural network's gradients, the statistics, the history cache, the importer, the CSV export, the settings file and the two languages.
