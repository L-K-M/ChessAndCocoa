# Changelog

## Unreleased

- Do not offer a game that you left for a new one once the new game is
  over. Starting the next game also no longer brings back practice
  positions from it that you had solved or removed.

## 0.3.0 - 2026-12-27

- Explain why a move was weaker: what it lost, allowed or missed, what let
  that happen, and what the better move does about it. Notes name the idea,
  such as a fork or an unguarded piece, and end with a habit for the next
  game. Every reason is checked on the board, and a threat only counts as
  an old one when it worked before the move as well. In a game that is
  already decided, the coach only speaks up when something concrete was
  lost or missed.
- Judge moves more fairly. Some good moves were called weak after too short
  a look. When two looks at a move disagree, the coach now searches that
  move and the best one longer.
- Mention won or lost material only when it lasts. Taking a queen that was
  given up for a forced checkmate used to be praised.
- Offer the comparison with the coach's move inside the note about it.
- Practice your own mistakes. Positions where you went wrong come back a
  day later, then after longer pauses. The coach says what your new move
  does about the old problem and keeps the stronger move to itself until
  you ask. A setting turns this off and deletes the positions.
- Open the review with one habit to work on, and offer another try at
  each clear mistake.
- Try that habit in three new positions, most of them from other people's
  games. One or two moves work in each, and the coach explains your try.
- Help you win won games. When my king is alone, the coach asks for the
  next step toward checkmate, says how many moves it still takes, and warns
  when a stalemate is close. It announces a draw by repetition or the
  50-move rule before it happens, and suggests trades when you are ahead.
- Explain draws that throw a win away, by stalemate or by repetition, and
  bring them back for practice. In a king and pawn ending the note says
  for certain whether the game is still won, names the opposition, and
  tells a pawn that could simply have run from one that needed its king.
- Explain chess words when you ask. Tap the name of an idea, such as
  "Fork" or "Bad trade", to read what it means.
- Say what a mistake did to the game: "You were winning, and now the game
  is about even."
- Put a lost piece before a checkmate that was many moves away.
- Stop saying that a better move takes a piece out of danger when nothing
  threatened it, and stop explaining a weak move with a reply that works
  just as well against the better one.
- Keep every save on Android. One could be lost without an error when it
  happened while the app was looking for a game to continue.
- Return to the game when Android has ended the app in the background.
  The game and the review used to come back as an empty screen.
- Show bold text on iPhone and iPad.
- Read "You have a knight for my pawn and bishop" instead of "for my a
  pawn and a bishop".
- Redesign the interface: a warm daylight theme and an evening theme
  that follow the system, bundled Fraunces and Atkinson Hyperlegible Next
  fonts, a framed board whose last move slides into place, a calmer
  coaching panel, numbered move pairs, and "Show me why" replayed on the
  main board with a clearly marked frame.
- Home shows the saved game with its position, and new games are set up
  in one sheet. The review leads with the result and lays out moments and
  plans; settings are grouped.
- Make Gentle weaker: shallower selection, more candidate moves, and more
  frequent bounded concessions, including missed defenses. Player
  assessment stays at full strength.
- Add a rook plan that uses an open file to reach a pawn, with recorded
  intentions, move-impact feedback and hints. Occupying a file alone does
  not count as success; the plan must win material.

## 0.1.0

- First playable app: untimed games against Gentle, Steady and Keen
  opponents, with Stockfish 19 running in-process.
- Plan-aware opponent with three families (weak king square, weak unit,
  passed pawn), a one-reply plan probe, and frozen decision records.
- Two-axis feedback on every player move (quality and plan impact),
  evidence-checked claims, "Show me why", progressive hints, takebacks,
  save and resume, and a post-game review.
- Desktop research harness for the concept's decision experiments.
- Relicensed under GPL-3.0-or-later to ship Stockfish.
