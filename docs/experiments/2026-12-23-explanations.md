# Reasons instead of grades

How often does the feedback on a weak move tell the player why it was weak? Until now most of it only named a stronger move. This measures the change to notes that say what the move lost, allowed or missed, and checks that what they say is true.

## Setup

- **Moves**: games between players rated below 1300 from the January 2013 export of the [Lichess open database](https://database.lichess.org/) (CC0), one random move per game. The rules were written while reading the first 400 moves. The other 300 were drawn afterwards and only used for measuring.
- **Feedback**: `harness explain` assesses each move the way the app does, at full strength and with default settings.
- **Before** is main at `518204e`. Both versions saw the same engine searches. The later one also [looks again](#was-the-move-weak-at-all) before it calls a move weak. That changed the grade of six moves, none of which had a concrete reason before. Both columns use the later grades.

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
| Weak moves | 175 | 123 |
| Concrete reason, before | 42 (24%) | 27 (22%) |
| Concrete reason, after | 113 (65%) | 66 (54%) |
| No note, because the game was already decided | 31 | 23 |
| Concrete reason among the notes shown | 78% | 66% |

On the new moves the rest of the notes name my best answer and what it does (30) or only the stronger move (4).

Good moves get fewer comments than before: 27 of 177 on the new moves, down from 52. Praise for completing an ordinary trade or for taking bait is gone.

## Was the move weak at all?

The first search compares three moves and shares its nodes between them, so the second and third are seen less deeply than the best. For 1,669 moves that it listed in the puzzle positions and called weak, a search of the move alone called 131 good. With 2,000,000 nodes for each of the two moves, 85 of the 131 are indeed good, meaning at most half a pawn worse than the best move, and 46 are weak after all. Neither search can be trusted alone in such a case:

| How the 131 moves are graded | Agrees with the long searches |
|---|---|
| The shared search, as before | 46 |
| The played move alone, 250,000 nodes | 85 |
| Each move alone, 250,000 nodes | 92 |
| Both moves in one search, 1,000,000 nodes | 90 |
| **Each move alone, 500,000 nodes** | **104** |

The coach now does the last when the first two disagree. That was the case for 17 of the 982 moves and tries from the games. When both call a move weak, the coach leaves it at that: the long searches confirmed 54 of 60 such moves.

## Are the notes true?

A separate script, written with python-chess and its own exchange counting, reads every sentence and tests it on the board: who guards what, which piece can be taken, what a line wins, whose piece is meant. It read the notes on the 700 moves above and on the mistakes that lead into 1,680 rated Lichess puzzles (CC0). The puzzles showed errors in the first version of the notes that the games had hardly touched:

| Sentences the script could not confirm | First version, `6c5db02` | Corrected |
|---|---|---|
| 700 moves from games | 3 of 902 | 0 of 886 |
| 1,680 mistakes from puzzles | 154 of 5,995 | 8 of 5,942 |

Typical errors were a king called shut in while it had a square, a line called open with a piece still on it, a piece called trapped when only a check held it there, and an attack on a guarded piece counted as a win. The eight sentences that remain say that a move made a win possible, while the script finds the same moves on the board before it. The engine agrees with the notes: in seven cases the player still had an answer then, and in the last the move turned a lost knight into a lost rook.

"I was already threatening this" cannot be settled by looking at the board, because the player may have had an answer. A second script let the player pass, played the opponent's first move and asked the engine what it wins. In the first version it contradicted 72 of 499 such sentences: the threat did not work until the move gave up the answer to it. The app now makes that search itself before it says so. In the final run the script flagged 4 of 406 such sentences. In each, the same capture was legal beforehand, but the engine estimated its cost at less than 30% of the cost after the move. Another 9 fell between 30% and 60%.

A true sentence can still be a poor reason. An early draft of the notes praised the stronger move for things the played move did as well, for attacks on guarded pieces, or for nothing but a check. The first script found this in 59 of 938 sentences and now finds none: whatever the coach says about a stronger move is something the played move lacks.

Material can also come back. A third script followed each win that a note claims to the end of the engine's line. "You win my queen" turned up where I had given the queen up for a forced mate: all 63 comments of this kind on the puzzles were about bait, and 8 of 63 on the games. In a few notes a piece was called lost that the player won back a move later. A win or a loss now has to last, or it is not mentioned.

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
| Unguarded piece | 101 | 89% |
| Deflection | 58 | 51% |
| Removing the guard | 58 | 100% |
| Promotion | 49 | 100% |
| Overloaded guard | 43 | 86% |
| Pin | 42 | 97% |

The coach names one idea per puzzle, while Lichess can list several themes. Deflection is the least certain name: in many of the other cases Lichess lists a pin or a discovered attack for the same moves. The table leaves out 32 puzzles whose idea has no Lichess theme, such as a bad trade or a double threat, and 97 for which the coach finds no idea.

## Practice

Practice turns a clear mistake into a position to try again. The 134 mistakes and blunders among the 700 game moves give 101 positions, the 1,561 among the puzzles 1,413. The others are left out because the game was already decided, the analysis disagreed with itself, or no habit fits. In a one-off check that is not part of the harness, the best move and the alternatives from the analysis of each position were played as new tries.

| What the coach says after a try | Games | Puzzles |
|---|---|---|
| **The try solves the position** | **177** | **2,566** |
| What it does about what the old move allowed | 44 | 1,344 |
| What the old move cost, often with the answer to my idea now | 44 | 1,004 |
| What becomes of my strong reply | 37 | 79 |
| What it wins | 24 | 54 |
| Only what it does on the board, or a principle | 20 | 60 |
| Only that it is better | 8 | 25 |
| **The try falls short** | **105** | **1,481** |
| What is still wrong, or what I could answer | 98 | 1,374 |
| No comment | 7 | 107 |

After a try that falls short the coach never named the stronger move as the answer. In 22 comments its name comes up as a square or as a later move of the line they show. The script questioned 17 of the 4,081 sentences about solved tries. Read one by one, with the engine's line for the unclear ones, none was wrong.

Some answers show a move of mine and the reply to it. Of 503 replies, 13 scored more than 0.8 pawns below the higher of the engine's scores before my move and after it. In 12 of those cases the player was still ahead. At a million nodes per search, the engine chose the suggested reply in 10 of the 13 cases. In the other three it found a faster mate or a larger advantage. These replies illustrate a way to answer the threat. They need not be the best move.

## Limits

- True is not the same as helpful. Nobody has tested whether players make fewer of these mistakes after reading the notes.
- The names compare one move at a time with the engine's line, so a long positional mistake still ends in "was stronger".
- All games are standard ones from one month of one site.
- The scripts are not part of the repository. They judge what a sentence says about the board, not whether it is the best thing to say.
