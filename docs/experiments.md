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
