# Labelled puzzles

`sample.tsv` holds 196 positions from the [Lichess puzzle database](https://database.lichess.org/#puzzles),
which Lichess releases into the public domain (Creative Commons CC0). `TacticsTest` compares the names
the coach gives to ideas with the themes that Lichess and its users gave them.

Columns, separated by tabs: puzzle id, position before the mistake (FEN), moves (UCI, the first one is the
mistake), rating, and themes. The sample takes 14 puzzles for each of 14 themes at random from the
first 627,779 rows of the export downloaded on 2026-12-22, among those rated 1300 or lower, played at
least 3,000 times, with a popularity of 90 or more and a rating deviation of 90 or less.
