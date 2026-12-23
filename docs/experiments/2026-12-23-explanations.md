# Reasons instead of grades

How often does the feedback on a weak move tell the player why it was weak? Until now most of it only named a stronger move. This measures the change to notes that say what the move lost, allowed or missed, and checks that what they say is true.

## Setup

- **Moves**: games between players rated below 1300 from the January 2013 export of the [Lichess open database](https://database.lichess.org/) (CC0), one random move per game. The rules were written while reading the first 400 moves. The other 300 were drawn afterwards and only used for measuring.
- **Feedback**: `harness explain` assesses each move the way the app does, at full strength and with default settings.
- **Before** is main at `518204e`. Both versions saw the same engine searches.

```sh
./gradlew :harness:installDist
harness/build/install/harness/bin/harness explain --positions moves.txt --cache searches.jsonl --transcript notes.txt
harness/build/install/harness/bin/harness explain --positions themes.tsv --cache searches.jsonl --transcript notes.txt
harness/build/install/harness/bin/harness motifs themes.tsv
```

`moves.txt` holds one game per line in SAN, up to and including the move to explain. `themes.tsv` holds puzzles in the columns of the [Lichess puzzle database](https://database.lichess.org/#puzzles) (id, FEN, moves, rating, themes). The first move of a puzzle is the mistake that makes it possible, so `explain` explains that move.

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

A separate script, written with python-chess and its own exchange counting, reads every sentence and tests it on the board: who guards what, which piece can be taken, what a line wins, whose piece is meant. It read the notes on the 700 moves above and on the mistakes that lead into 1,680 rated Lichess puzzles (CC0). The puzzles showed errors in the first version of the notes that the games had hardly touched:

| Sentences the script could not confirm | First version, `6c5db02` | Corrected |
|---|---|---|
| 700 moves from games | 3 of 902 | 0 of 900 |
| 1,680 mistakes from puzzles | 154 of 5,995 | 8 of 5,967 |

Typical errors were a king called shut in while it had a square, a line called open with a piece still on it, a piece called trapped when only a check held it there, and an attack on a guarded piece counted as a win. The eight sentences that remain say that a move made a win possible, while the script finds the same moves on the board before it. The engine agrees with the notes: in seven cases the player still had an answer then, and in the last the move turned a lost knight into a lost rook.

"I was already threatening this" cannot be settled by looking at the board, because the player may have had an answer. A second script let the player pass, played the opponent's first move and asked the engine what it wins. In the first version it contradicted 72 of 499 such sentences: the threat did not work until the move gave up the answer to it. The app now makes that search itself before it says so. Of 403 sentences 3 are left, where the same capture was there before but the engine finds it less harmful.

A true sentence can still be a poor reason. An early draft of the notes praised the stronger move for things the played move did as well, for attacks on guarded pieces, or for nothing but a check. The first script found this in 59 of 938 sentences and now finds none: whatever the coach says about a stronger move is something the played move lacks.

The names of the ideas were compared with the themes Lichess gives the same puzzles. A sample of 196 of them is part of `TacticsTest`.

| Name | Puzzles | Lichess agrees |
|---|---|---|
| Checkmate | 359 | 100% |
| Back-rank mate | 200 | 70% |
| Fork | 175 | 78% |
| Smothered mate | 131 | 100% |
| Discovered attack | 122 | 100% |
| Skewer | 110 | 99% |
| Trapped piece | 103 | 99% |
| Unguarded piece | 102 | 88% |
| Deflection | 58 | 51% |
| Removing the guard | 58 | 100% |
| Overloaded guard | 43 | 86% |
| Pin | 42 | 97% |
| Promotion | 37 | 100% |

The coach names one idea per puzzle, while Lichess can list several themes. Deflection is the least certain name: in many of the other cases Lichess lists a pin or a discovered attack for the same moves. The table leaves out 31 puzzles whose idea has no Lichess theme, such as a bad trade or a double threat, and 109 for which the coach finds no idea.

## Limits

- True is not the same as helpful. Nobody has tested whether players make fewer of these mistakes after reading the notes.
- The names compare one move at a time with the engine's line, so a long positional mistake still ends in "was stronger".
- All games are standard ones from one month of one site.
- The scripts are not part of the repository. They judge what a sentence says about the board, not whether it is the best thing to say.
