# New positions for a lesson

After a game the review picks one habit to work on. Until now the player could only try the same positions again, and solving one of those can be a feat of memory. This describes where the three new positions offered with a lesson come from, and what was checked.

## How they are chosen

```sh
scripts/build-stockfish-host.sh
./gradlew :harness:installDist
harness/build/install/harness/bin/harness positions --puzzles puzzles.tsv \
  --out app/src/main/assets/practice/new-positions.json --list positions.tsv --workers 8
```

`puzzles.tsv` holds id, FEN, moves, rating and themes from the [Lichess puzzle database](https://database.lichess.org/#puzzles) (CC0). This run used 4,000 puzzles rated 500 to 1300, with a popularity of 90 or more, at least 1,000 plays and a rating deviation of 90 or less, in the order of a hash of their ids. The harness adds 3,000 random positions with king and pawn against king, the same ones every time.

A puzzle gives up to two positions: the mistake that makes it possible, and the answer to that mistake. The first keeps the real mistake. For the second and for the endings, the weak move is the best of those that fail, which is the most tempting one. Each position goes through the coach like a move in a game. It is used when

- there are at least five legal moves, and no more than one other move comes within half a pawn of the best one,
- the best move leaves the player no worse than two pawns down,
- the weak move is a clear mistake for the same rules that pick the player's own mistakes for practice, so the coach knows a habit that would have helped, and
- the coach can say what the best move does about it, and not only that it is better.

The habit also has to lead to the answer. The answer to a mistake is something to win, so it serves only the three habits about the player's own chances. An ending serves only the three habits about pawn endings, and "lead with the king" only when the king goes to the pawn's file or within two files of it.

Of the 3,906 positions that remain, up to 24 for each habit are kept: the easiest by puzzle rating, taking turns between ideas and colors, and one per puzzle and habit. A habit needs at least three.

| Habit | Usable | Kept |
|---|---|---|
| Ask what a piece has been guarding | 233 | 24 |
| Look first at what my move attacks | 495 | 24 |
| Count a trade before you capture | 30 | 24 |
| Check the new square | 44 | 24 |
| See what leaving a line opens up | 114 | 24 |
| Keep guards connected | 5 | 5 |
| Keep a free square | 50 | 24 |
| Look at every check, capture and threat I could answer with | 637 | 24 |
| Look for pieces that nothing guards | 71 | 24 |
| Look at your own checks and captures | 594 | 24 |
| Take the king's last squares | 1,501 | 24 |
| Lead with the king in a pawn ending | 25 | 24 |
| Count the race | 13 | 13 |
| Stay in front of the pawn | 94 | 24 |

Seven habits have none. They are avoiding trades while behind, bringing pieces out, castling, keeping the king covered, keeping pawns together, avoiding stalemate and making progress, where rarely one or two moves decide. In the notes on 700 moves from real games, 169 of the 180 habits named are among the 14.

## Are they right?

- A search of 1,500,000 nodes, several times the coach's own, agrees with 304 of the 306 answers to within 0.6 pawns. In the other two the answer also wins, by more than three pawns. Every mistake costs at least 1.5 pawns. In 77 positions a second move is as good as the answer; the coach accepts it.
- The [sentence check](2026-12-23-explanations.md#are-the-notes-true) read all 409 sentences the coach says after the best moves, and confirmed every one on the board. For the pawn endings it used the separate solver from the [endings experiment](2026-12-24-endings.md#the-tables).
- `NewPositionsTest` plays all of them with the rules, and one position of each habit through the coach with Stockfish.

Reading the chosen positions turned up two faults in the coach, now corrected:

- In a pawn race the note said "bring your king out in front and let the pawn follow", although the better move was to run. A pawn that the lone king cannot catch any more now has its own reason and its own habit.
- A better move that took back with checkmate was praised for keeping the queen safe. It now says "You found checkmate".

An independent review of the first set found positions whose habit explained the weak move but did not lead to the answer. The rules above about habits come from that. It also pointed out that the habit was out of sight during the round, so the practice screen now shows it from the start. For the player's own mistakes it still appears after the first try, because there it would be a hint.

## What this does not show

Whether players do better in their next game is untested, and so is the difficulty: Lichess ratings come from people who knew that there was something to find, as the player does here. The pawn endings have no rating at all.
