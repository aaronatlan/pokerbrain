# Experiments

All numbers come from the headless arena (`pokerbrain.lab`), run on the real game engine. Results are in big blinds per 100 hands, with a 95 % confidence interval.

```bash
mvn -q compile exec:java -Dexec.args="--players adaptive,fish --hands 40000 --iterations 500"
```

By default the arena plays **duplicate** deals: each deal is replayed once per player with the agents rotated by one seat, so every agent gets the same cards in the same seats. Luck cancels out to a large extent, and the confidence interval is computed over deal groups, which are independent. With three bots and 30,000 hands this shrinks the interval from ±31 to ±20 BB/100. `--no-duplicate` switches to plain play.

Stacks are reset to the starting depth before every hand (cash game). Blinds are 5/10.

## Push/fold equilibrium, heads-up, 10 BB

`pushfold` plays the CFR+ equilibrium of the heads-up push/fold game (small blind shoves or folds, big blind calls or folds) and falls back to the TAG bot outside that game.

| Opponent | Push/fold Nash (BB/100) |
|---|---|
| TAG | +8.9 ± 1.5 |
| Calling station | +0.3 ± 1.9 |
| LAG | +1.2 ± 1.6 |
| Itself | +0.1 ± 0.1 |

100,000 hands each. An equilibrium cannot lose on average, but it does not try to exploit anyone either: it breaks even against the bots that happen to call and shove close to the equilibrium ranges, and beats the TAG bot, whose limp-and-fold preflop play is far from it.

The solver itself (`pokerbrain.solver.PushFoldSolver`) reaches an exploitability below 0.01 mBB per hand in 1,000 iterations (about 40 ms) and finds the published frequencies: at 10 BB the small blind shoves 58 % of hands and the big blind calls 37 %.

## Opponent modeling, 100 BB

`adaptive` keeps statistics on every opponent from public actions only (VPIP, PFR, how often they fold to a bet, postflop aggression, smoothed towards a prior while the sample is small). Postflop, it estimates each opponent's range as their best hands up to their PFR (if they raised preflop) or VPIP, computes its equity against those ranges, and then:

- value bets thinner and bigger against players who rarely fold, and only bluffs when the opponents fold often enough for the bluff to pay;
- calls against the pot odds, more loosely against players who bet a lot and more tightly against passive ones.

`adaptive-static` is the same agent with learning turned off (the model stays on its prior). It isolates what the opponent model adds.

| Opponent | TAG bot | Adaptive, no model | Adaptive |
|---|---|---|---|
| Calling station | −37.7 ± 13.3 | +81.0 ± 9.5 | **+133.1 ± 11.2** |
| LAG | +21.6 ± 13.7 | +85.9 ± 10.2 | **+117.5 ± 11.7** |
| TAG | 0 (mirror) | +45.4 ± 5.9 | **+67.2 ± 7.3** |

Heads-up, 40,000 hands each. Head to head, `adaptive` beats `adaptive-static` by **+22.2 ± 3.8** BB/100.

At a four-handed table (adaptive, TAG, calling station, LAG; 40,000 hands) the adaptive agent wins +223.8 ± 15.9 BB/100, against +164.2 ± 14.4 for the version without a model.

Two limits worth keeping in mind. The ranges come from preflop statistics only and are not narrowed by later betting. And the opponents are fixed bots: they never adapt back, which is the most favorable setting for an exploitative agent.

## Learned agent (Deep Monte Carlo), 100 BB

`qbot` is a small neural network trained by self-play, in pure Java (`pokerbrain.learn`). It sees 20 features computed from public information only: street, preflop hand strength, equity against the opponents' estimated ranges (from the same opponent model as `adaptive`), pot odds, stack depth, position, betting so far this street, and the opponents' statistics. It outputs one value per action among fold, check/call, half pot, pot and all-in.

Training follows Deep Monte Carlo (the method of DouZero): the network regresses the final result of the hand, in big blinds, for each action it took, with no bootstrapping.

- Network 20 → 64 → 64 → 5, ReLU, Kaiming initialization.
- AdamW with a cosine learning rate from 1e-3 to 1e-4, Huber loss, gradient clipping, minibatches of 256 from a replay buffer of 400,000 decisions.
- ε-greedy exploration decaying from 0.25 to 0.03.
- 60 iterations of 40,000 hands at tables of 2 to 4 players. Opponents are drawn from a pool of fixed agents and from up to four frozen copies of the network.

The implementation was checked before any long run: the network overfits a small batch, and the backpropagated gradient matches finite differences (`MlpTest`).

**Run 1** used a pool of four agents (TAG, calling station, LAG, adaptive) and kept the model with the best mean. On new deals it beat all four by a wide margin, but lost to an agent it had never met, `adaptive-static`, by −86.6 ± 18.8 BB/100. It had learned to exploit its pool rather than to play well.

**Run 2** added `adaptive-static` and `maniac` (bets the pot at every decision, a baseline that shows how much blind aggression earns against these bots) to the pool, and kept the model with the best *worst* result instead of the best mean. That is the model shipped in the app.

![Training curves](screenshots/qbot-training.png)

Evaluation of the shipped model on deals never used in training or model selection (40,000 duplicate hands each):

| Opponent | QBot (BB/100) | For comparison |
|---|---|---|
| TAG | +136.7 ± 14.1 | adaptive: +67.2 |
| Calling station | +252.8 ± 18.8 | adaptive: +133.1 |
| LAG | +224.7 ± 21.7 | adaptive: +117.5 |
| Adaptive | +86.4 ± 15.2 | |
| Adaptive, no model | +15.5 ± 12.2 | run 1: −86.6 |
| Maniac | +815.9 ± 47.6 | TAG: +543.3 |

At a four-handed table (QBot, adaptive, TAG, calling station) QBot wins +212.7 ± 21.5 BB/100 and the adaptive agent +103.1 ± 16.4.

The maniac baseline loses to every bot (−543 against TAG, −663 against the calling station), so QBot's results do not come from blind aggression.

What the curves show:

- **Evaluation is unstable.** Some checkpoints collapse (iterations 20 and 30 of run 2) and recover at the next one. With Monte Carlo targets and a changing policy, a few thousand gradient steps can move the policy a lot. Selecting on a held-out evaluation, then confirming on fresh deals, is what makes the shipped model trustworthy; the last checkpoint would not have been a safe choice.
- **The loss goes up while play improves.** The targets are the hand results, and as exploration decreases the agent plays bigger pots more deliberately, so the variance of the targets grows. The training loss is not a measure of play quality here; the arena is.
- **The pool decides what is learned.** Adding two opponents fixed the weakness of run 1 at a cost against the bots it already beat. Results against fixed bots are an upper bound: none of them adapts back.

## Push/fold under ICM

In a tournament the chips a player wins are worth less than the chips they lose, because busting ends every chance of a prize. The Independent Chip Model (Malmuth-Harville) turns the stacks of the whole table into each player's expected share of the prize pool; the push/fold solver then uses those shares as payoffs instead of chips. The tournament game is not zero-sum (players outside the hand gain when someone busts), so each player minimizes regret on their own payoff and convergence is checked with the gain of a best response, which ends below 10⁻⁵ % of the prize pool in every spot below.

Three players left, two paid (65 % and 35 %), the third player has folded. Stacks in big blinds, small blind first:

| Stacks (SB, BB, other) | SB shoves | BB calls |
|---|---|---|
| Chip EV, 10 BB effective | 58.3 % | 37.3 % |
| 10, 10, 10 | 80.1 % | 18.4 % |
| 10, 10, 30 | 59.3 % | 29.6 % |
| 30, 10, 10 | 100 % | 12.5 % |
| 10, 30, 10 | 38.0 % | 18.3 % |

On an even bubble the big blind calls with half as many hands as in chips, and the small blind exploits it by shoving 80 % of hands. A big stack covering a short one shoves everything, while a short stack facing a big stack that covers it shoves far tighter, since losing ends its tournament but not the other player's. With two players and winner-take-all the model is linear in chips and the solver returns the chip EV equilibrium exactly, which a test checks; another test checks the ICM computation against an enumeration of every finishing order.

## ICM bots in sit-and-gos

In tournament mode the bots play every decision that puts their stack at risk under ICM. When everyone folds to the small blind with 15 big blinds or less, the two blinds play the ICM push/fold equilibrium for the actual stacks of the table. Facing a shove or a bet of at least a third of their stack, they compute the equity they need from the prize-pool share they keep after each outcome,

$$e^* = \frac{U_{\text{fold}} - U_{\text{lose}}}{U_{\text{win}} - U_{\text{lose}}},$$

and call only above it (preflop, their equity is taken against the shoving range of the equilibrium for that stack depth). Below 10 big blinds they open by shoving rather than with a small raise. Prizes already locked in by the players left are removed first, so a player who busts in the hand is worth zero.

Measurement: 6-player sit-and-gos, 50 BB stacks, blinds up every 10 hands, three TAG bots playing under ICM against three plain TAG bots in alternate seats. Each deal is played twice with the groups swapped, 2000 pairs (4000 tournaments, 64 hands on average). Neutral share is 16.67 % of the prize pool per bot.

| Group 1 | Group 1 share | Plain TAG share | Difference per bot |
|---|---|---|---|
| Same short-stack logic, valued in chips | 17.10 % | 16.23 % | +0.87 ± 0.27 points |
| ICM | 17.64 % | 15.69 % | +1.94 ± 0.26 points |

The first line is an ablation: the same rules with chip-EV utilities (winner-take-all ICM, which is linear in chips). Part of the gain comes from simply playing short stacks better, and ICM adds about one more point of prize pool per bot on top of it. The opponents are fixed rule-based bots, so these numbers measure the gain against them, not against strong players. Reproduce with `mvn -q compile exec:java -Dexec.mainClass=pokerbrain.lab.TournamentLab -Dexec.args="--pairs 2000"` (add `--chip-model` for the ablation).

## Performance

JMH micro-benchmarks, Apple M5 Pro, JDK 21 (`mvn -Pbench verify`, results in `target/jmh.json`).

| Operation | Time |
|---|---|
| 7-card evaluation, readable evaluator (`engine/`) | 4,952 ns |
| 7-card evaluation, best of 21 five-card lookups (previous method) | 62.7 ns |
| 7-card evaluation, single lookup (current) | **10.5 ns** |
| Monte Carlo equity, 10,000 deals against 2 random hands | 712 µs (was 2,995 µs) |
| Equity against a range (top 20 %), 1,000 deals | 89.8 µs (was 212.8 µs) |
| Push/fold equilibrium at 10 BB, 2,000 CFR+ iterations | 75.5 ms |

The single lookup uses two tables derived from the five-card table at startup. With seven cards, a flush rules out quads and full houses (only two cards are left outside the suit), so a flush hand is ranked by the 13-bit mask of its suited ranks alone (8,192 entries). Any other hand depends only on the multiset of its seven ranks: there are 49,205 of them, keyed by the sum of 5^rank and stored in an open-addressing hash table. Both tables are filled with the previous method, so the values are identical by construction, which a test checks on a million random hands.

The five-card lookup table itself (2.6 million entries) takes about 0.8 s to generate. It is now cached in `~/.pokerbrain/cache` with a CRC32 checksum and loads in a few milliseconds; a missing or corrupted file is regenerated.

Test coverage (JaCoCo, `mvn verify`, report in `target/site/jacoco`): 64 % of lines overall, 80 to 96 % in the engine, solver, arena and hand history model. The JavaFX controllers are not covered by unit tests.
