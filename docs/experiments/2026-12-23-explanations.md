# Reasons instead of grades

How often does the feedback on a weak move tell the player why it was weak? Until now most of it only named a stronger move. This measures the change to notes that say what the move lost, allowed or missed, and checks that what they say is true.

## Setup

- **Moves**: games between players rated below 1300 from the January 2013 export of the [Lichess open database](https://database.lichess.org/) (CC0), one random move per game. The rules were written while reading the first 400 moves. The other 300 were drawn afterwards and only used for measuring.
- **Feedback**: `harness explain` assesses each move the way the app does, at full strength and with default settings.
- **Before** is main at `518204e`. Both versions saw the same engine searches.

```sh
./gradlew :harness:installDist
harness/build/install/harness/bin/harness explain --positions moves.txt --cache searches.jsonl --transcript notes.txt
harness/build/install/harness/bin/harness motifs themes.tsv
```

`moves.txt` holds one game per line in SAN, up to and including the move to explain.

## Results

A reason is concrete when it names what was won, lost or missed, or what the move allowed or gave up. "Nf3 was stronger" is not.

| Inaccuracies, mistakes and blunders | First 400 moves | 300 new moves |
|---|---|---|
| Weak moves | 177 | 125 |
| Concrete reason, before | 42 (24%) | 27 (22%) |
| Concrete reason, after | 112 (63%) | 69 (55%) |
| No note, because the game was already decided | 34 | 22 |
| Concrete reason among the notes shown | 78% | 67% |

On the new moves the rest of the notes name my best answer and what it does (30) or only the stronger move (4).

Good moves get fewer comments than before: 30 of 175 on the new moves, down from 48. Praise for completing an ordinary trade is gone.

## Are the notes true?

A separate script, written with python-chess and its own exchange counting, read every sentence of both transcripts and tested it on the board: who guards what, which piece can be taken, what a line wins, whose piece is meant. It confirmed 901 of 902 sentences. The remaining one is right, but the script does not count a queen that is lost and won back by promotion.

A true sentence can still be a poor reason. An earlier version of these notes praised the stronger move for things the played move did as well, for attacks on guarded pieces, or for nothing but a check. The script found this in 59 of 938 sentences. Now it finds none: whatever the coach says about a stronger move is something the played move lacks.

The names of the ideas were compared with the themes of 1,680 rated puzzles from the [Lichess puzzle database](https://database.lichess.org/#puzzles) (CC0). A sample of 196 of them is part of `TacticsTest`.

| Name | Puzzles | Lichess agrees |
|---|---|---|
| Checkmate | 359 | 100% |
| Back-rank mate | 200 | 70% |
| Fork | 173 | 79% |
| Smothered mate | 131 | 100% |
| Discovered attack | 130 | 100% |
| Trapped piece | 110 | 92% |
| Skewer | 110 | 99% |
| Unguarded piece | 100 | 89% |
| Removing the guard | 70 | 98% |
| Promotion | 37 | 100% |
| Pin | 42 | 95% |
| Overloaded guard | 34 | 97% |

The coach names one idea per puzzle, while Lichess can list several themes. For 106 puzzles the coach gives no name. The table leaves out names that have no Lichess theme.

## Limits

- True is not the same as helpful. Nobody has tested whether players make fewer of these mistakes after reading the notes.
- The names compare one move at a time with the engine's line, so a long positional mistake still ends in "was stronger".
- All games are standard ones from one month of one site.
