# Chess & Cocoa: implementation design

This document maps the concept brief ([`chess_and_cocoa_concept.md`](../chess_and_cocoa_concept.md), v0.4) onto the code. The brief stays the source of the requirements; this file records how they are met, what was measured, and what is still open.

## 1. Modules and layers

Each layer talks only to the one directly below it. The UI never runs chess rules or engine searches itself.

```text
app        ui/ (Compose screens)
             |  intents, StateFlow<SessionState>
           session/ (GameSession: revisions, cancellation, persistence; PracticeBook)
             |                         \
coach      game/Coach (facade)        data/ (GameStore, PracticeStore, PreferencesStore)
             |
           decide/  assess/  plan/  evidence/  teach/  render/  facts/  analysis/
             |                                                   |
chess      rules core (Position, Game)            engine  UCI client (UciEngine)
                                                             |
app        nativeengine/ (JNI) ----------------------> libcocoafish.so (Stockfish 19)
```

| Module | Kind | Responsibility |
|---|---|---|
| `:chess` | Kotlin/JVM | Legal moves, FEN, SAN, outcomes, static exchange, absolute pins, piece identity across a game. The only rules authority (concept Section 14.3). |
| `:engine` | Kotlin/JVM | UCI protocol, score kinds with perspective, bounds, MultiPV, `searchmoves`, cancellation. Engine-agnostic: speaks FEN and UCI strings. |
| `:coach` | Kotlin/JVM | Everything the concept calls the teaching opponent: plans, move selection, assessment, evidence, teaching policy, templates. Pure Kotlin, testable on the desktop. |
| `:app` | Android | Compose UI, session controller, persistence, the JNI transport to the in-process engine. |
| `:harness` | Kotlin/JVM | Desktop research harness for the decision experiments (Section 16.7). Never shipped. |

Stockfish 19 is vendored unmodified under [`third_party/stockfish/`](../third_party/stockfish/PROVENANCE.md) and compiled with the NDK into `libcocoafish.so`, with its network embedded. One engine runs per process: the JNI bridge redirects the process-wide `std::cin` and `std::cout` to pipes, so the app keeps a single engine for its lifetime.

## 2. The decision pipeline

A computer move ([`MoveSelector`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/decide/MoveSelector.kt)):

1. Revalidate open plan episodes: goal reached, target lost, dependency broken, stalled.
2. Root search with the difficulty's own node budget (the opponent's view, not the analyst's).
3. Obligations: forced move, check, mate threat, material threat. Check and forced moves suspend plans.
4. Up to `maxPlans` plans: the open episode first, then new bindings. For each, the plan policy proposes a move and the one-reply probe tests it.
5. Choose the surviving plan move (continuity first), or the baseline: best move, tactic, or a seeded difficulty concession.
6. Freeze a `DecisionRecord` with candidates, plan snapshot, probe branches, `planRole`, `selectionBasis` and the plan-free counterfactual move.

The plan policy ([`PlanPolicy`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/plan/PlanPolicy.kt)) is one deterministic function: the template's legal actions, searched with root-restricted analysis at a fixed node budget, kept only within the quality window of the unrestricted best. Live play and the probe call it with identical inputs, and searches are single-threaded, node-limited and start from a cleared hash, so the same position gives the same move (policy identity).

The probe ([`PlanProbe`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/plan/PlanProbe.kt)) tests the three strongest replies plus one template challenge, then applies the policy once after each. A reply within 50 centipawns of the best reply is strong at every difficulty, so a gentler profile never checks more replies. A plan is refuted when a strong reply leaves it without an acceptable continuation or ends the game.

### Difficulty

Gentle searches 2,000 nodes for up to 12 candidate moves. When no plan is selected and an eligible alternative exists, its seeded fallback has a 70% chance to choose another ranked move within 400 centipawns of its best estimate. It can miss a material defense or choose a weaker legal response to check. Forced single moves and known mate scores are protected. Steady and Keen retain their original profiles and protected defenses.

A deliberate concession carries no plan claim and is disclosed in the review. Plan policy, probe and player-assessment budgets stay fixed; weakening the opponent never weakens the checker. These profiles do not claim a human Elo.

### Plan families

| Family | Target | Steps | Success (checked outside the template) |
|---|---|---|---|
| Attack a weak king square | A square in front of the enemy king that only the king defends (f7 before castling) | Add attackers, create a mate threat, strike | Checkmate, or material won by the strike |
| Win a weak unit | An enemy piece or pawn attacked at least as often as it is defended, or pinned | Add attackers, remove or attack defenders, pin, strike | The unit is gone and material was won |
| Promote a passed pawn | An own passed pawn on its fourth rank or beyond | Advance, control the stop square, remove a blocker, promote | A promoted piece that keeps its material |
| Invade through an open file | An enemy pawn in its own half of the board | Put a rook on an open file, enter the pawn's rank, capture | The target pawn is gone and material was won |

The third and fourth families address experiment E3's coverage gap. A plan applies only where it has at least one statically safe next step.

[`OpenFileTemplate`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/plan/OpenFileTemplate.kt) requires a specific pawn to win. It proposes quiet rook routes with a safe entry and a positive static exchange on the pawn, then uses the existing policy and one-reply probe. The owner-only route geometry is a candidate diagnostic, never a supporting variation. A blocked file, a poisoned entry or a defended pawn can remove the route. Merely reaching the file or the seventh rank never completes the goal.

## 3. Assessing the player's move

[`MoveAssessor`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/assess/MoveAssessor.kt) runs two independent axes (R3):

- **Quality**: the analyst's root search of the player's decision (started while the player thinks), with mate-aware categories. Its three lines share its nodes, which is enough to call the played move good but [not to call it weak](experiments/2026-12-23-explanations.md#was-the-move-weak-at-all). A move that looks weak there, or is not listed, gets a search of its own at the same budget. If only that one finds the move good, the best move and the played one each get a search twice as long, and those decide. A separate search that rates the played move above the best one lowers confidence instead of hiding the conflict.
- **Plan impact**: [`PlanImpactAssessor`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/assess/PlanImpactAssessor.kt) compares the played move with a reference move from the same parent position: the best move that does not address the plan. A move that ignores the plan gets `ALLOWS`; otherwise the policy's result after both moves decides `PREVENTS`, `DELAYS`, `FORCES_ADAPTATION`, `REDUCES_BENEFIT` or `ENABLES_OR_ACCELERATES`. A plan already failing after the reference yields "no supported material effect".

### Why a move was weaker

A grade alone teaches little. For a weaker move the assessor therefore looks for the reason, in this order:

1. **What it lost, allowed or missed.** [`Tactics`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/tactics/Tactics.kt) replays the analyst's line with the rules and finds where material or the king falls, then the idea that made it work: an unguarded piece, a bad trade, a fork, pin, skewer, discovered attack or double threat, a trapped piece, an overloaded, deflected or removed guard, a mating pattern, a promotion or a pawn that can no longer be stopped. A win without a nameable idea is shown only when the line is short enough to follow. A piece that falls or a pawn that promotes after the better move too is not held against the played one, and neither is an idea too small to account for the loss.
2. **What let it happen.** [`Reasons`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/tactics/Reasons.kt) compares the board before and after the move: the threat was already there, the piece stepped into it, a guard left, a line opened, a guard or an escape square was blocked, or the capture cost too much. Seeing the same moves on the board before is not enough to call a threat old, because the player may have had an answer that the move gave up. Unless the threat is a single capture or a checkmate in one, a short search lets the player pass and the opponent start the same way, and the reason keeps that line as its evidence. The note then says what the better move does about the threat. The same comparison explains a strong reply: the moved piece may have been guarding the square the reply lands on.
3. **What the best reply achieves**, when nothing falls at once: [`Replies`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/tactics/Replies.kt) recognises a mate threat, a gain of time, a pin, lost castling, doubled pawns and trades that help the side ahead. When the board shows it, the note adds what the stronger move does about that reply: it cannot be played any more, it loses the piece that plays it, or it no longer does what made it strong. A reply that is expected after the stronger move too, and works there as well, is not offered as a reason. A few opening and pawn principles come last.

A [draw that throws a win away](experiments/2026-12-24-endings.md) comes before all of these. For a stalemate the note names the squares the move took from the king. With king and pawn against king, [`KingAndPawn`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/endings/KingAndPawn.kt) has the exact result of every position, so the note can say that the win is gone "however well you play" and what the better king move does, such as taking the opposition. A pawn that the lone king could not have caught gets its own reason and habit: there the king is not needed in front, and counting the race is the lesson.

When none of this applies, the coach names the stronger move and, if there is one, an effect on the board that the played move lacks. A plain check or an attack on a well-guarded piece is not offered as a reason. In a game that is won or lost either way it says nothing unless something concrete was lost or missed: a small difference in the engine's score, or a mate more than three moves off, is no lesson there. When the note leads with the weaker move itself, it adds what became of the game, in clear cases only: winning means three pawns or more, about even means 0.6 or less.

On the concept's fixture (Section 13.2) this gives the required results: `3...Nf6` allows `Qxf7#` with the bishop on c4 named as support; `3...g6` delays the plan, not prevents it; `3...Qh4` stops the mate in one but is neither "prevents" nor a good move ([`ScholarFixtureTest`](../coach/src/test/kotlin/ch/lkmc/chessandcocoa/coach/ScholarFixtureTest.kt)).

## 4. Evidence, teaching and wording

Claims ([`Claims.kt`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/evidence/Claims.kt)) are typed, carry a certainty class and a disclosure rule, and hold their own continuation from an exact game state. [`ClaimVerifier`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/evidence/ClaimVerifier.kt) replays every continuation and re-checks rule-verified claims before anything is shown; a failing claim is dropped. Board marks and "Show me why" use the same claim objects, and every mark pairs colour with a shape.

[`TeachingPolicy`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/teach/Teaching.kt) picks one primary point per event: game end, then serious consequences (a checkmate more than three moves away comes after a lost piece), then plan impact (introduced by the recorded intention it refers to), then good tactics. An event carries the usual name of its idea, so a player can recognise a fork the next time. Tapping the name explains the word right there, in the note, the replay and the review, where the pieces it is about are on the board (concept Section 4.6). An event also carries a [`Habit`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/teach/Habit.kt): one thing to do on every turn that would have prevented this kind of mistake. Habits are named after what the player does, so different mistakes with one cure count as one lesson. That is the transferable idea of concept Section 12.2, and it follows [Heisman's advice](https://www.chess.com/blog/danheisman/spotting-and-avoiding-tactics) to ask of every candidate move which checks, captures and threats it allows. Commentary level only filters what is said. By default, intentions are revealed after the player's move touched them; review-only disclosure is also available. The opt-in **With my move** setting shows the frozen decision's aim alongside the opponent's move and keeps it readable until the player replies. It verifies the decision against that position, distinguishes a plan's causal role from a concurrent idea, describes a move that takes the plan's target as done (checked on the board), and never invents a plan. When no plan drove the move and it was neither forced nor a reply to check, it names the first plan the decision tested and turned down whose target still stands where the record says, and why, before any threat or tactic it answered; with no such plan and no threat or tactic, it names a verified effect of the move and says it chose no longer plan. A deliberate concession reads like an ordinary fallback, and check is stated as a fact of the position. Hints re-check the recorded plan against the current board first, so a target the opponent already took is not described as under pressure. Revealing an aim records the reply as assisted, including across saves, hiding the aim, and takebacks. [`Renderer`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/render/Renderer.kt) holds the English templates; a plan is called the reason for a move only when its recorded role allows it. Every piece except the one that just moved is "my" or "your", never "the", because the coach is also the opponent.

### Reading the position

The original [experiment](experiments/2026-10-16-open-file-results.md) found few plan events per game. That leaves much of an ordinary opening unexplained. [Dan Heisman’s coaching guidance](https://www.chess.com/article/view/qampa-with-coach-heisman-aug-30-2013) suggests looking for forcing moves and using different questions in quieter positions, such as which piece to activate or which pawn to promote. His [three-ply exercise](https://www.youtube.com/watch?v=26Fl3YTuskc) also asks players to consider a reply to their candidate. [Parfenova’s study of chess explanations](https://aclanthology.org/2026.blackboxnlp-1.21/) motivates keeping plausible explanations separate from evidence of how a decision was made.

On a live human turn, [BoardReading](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/render/BoardReading.kt) asks one question and gives the material differences from the player’s perspective. It prioritizes check and mating patterns, then pressure on pieces, passed pawns, development and king safety. A player who is a piece ahead is asked for an even trade. These are prompts to investigate. For instance, developing a knight with an attack may still lose tactically. The question uses board facts only and never reads a hidden decision. Quiet hides the reading.

Against a lone king the question teaches the method instead. [`LoneKing`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/endings/LoneKing.kt) counts the squares the king can still walk to and finds the next step: take squares away, bring the king closer, wait, or save an attacked piece. With one queen or rook it only asks for a kind of move that brings checkmate closer according to the exact [`MateTable`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/endings/MateTable.kt), which the app builds in the background when it starts. With more of them it names the ladder: the piece that holds the line and the rank or file where the next check belongs. It never names the move. The panel says what each move did to the king's room and how far checkmate is, and it announces a draw by repetition or the 50-move rule before it happens. The first hint asks the same question. A simulated player who does nothing but answer these questions [wins 228 of 240 games](experiments/2026-12-24-endings.md#do-the-questions-lead-to-checkmate), whichever fitting answer it picks.

[MoveEffect](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/evidence/MoveEffect.kt) looks at each move from its own starting position. After 1.e4 e5 2.Nf3 Nc6 the player can see how Nf3 attacked e5 and Nc6 defended it. The same checks explain alternative moves. A change on the board cannot establish the human’s intention. Only the frozen opponent decision supplies a reason.

[MoveComparison](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/teach/MoveComparison.kt) uses the last human assessment on the live branch, including turns with no teaching event. Its dashed arrow refers to the previous decision. The two examples replay the player's actual move and reply, and the analyst's choice with a possible continuation, from that same earlier position. The comparison prefers a demonstrated recapture against the same capture when available. It never starts another search. Older saves can illustrate the stored first move alone. A missing or conflicting choice, a disagreeing assessment or an illegal line suppresses the comparison. When the recorded centipawn scores differ by at most the existing Good threshold, the caption says they scored similarly. An exact move match needs just the actual replay.

Selecting a piece clears the historical arrow. For each legal destination, a cross identifies an example in which a legal reply captures the selected piece. The coach uses the captured square, including en passant, and checks for a legal recapture. These examples respect checks, pins and automatic draws. They show possibilities without claiming a forced reply or a losing exchange. Inspection and comparison leave assistance, saved plans and move history unchanged. Quiet hides both additions. A requested move hint replaces the historical arrow with a solid one.

Hints use the existing full-strength search. The first checks immediate danger and, where disclosure permits, the standing plan. The second gives a piece and a task. The last illustrates the engine’s move and optionally a second candidate with an exact score within a nominal 50 centipawns, using the coach’s separate mate comparison. A node-limited best move can have only a bound, so no claim of equal strength is made. Each line is checked from the live game, including draw history, and stops after at most three plies. The player can step through the example and return without committing any moves.

The tests cover board facts, legal variations and interaction. Whether players transfer these ideas to a new position still needs a learner study.

### Practice

Recalling something fixes it in memory better than [reading it again](https://pubmed.ncbi.nlm.nih.gov/16507066/), and the longer it should last, [the longer the best pause](https://pubmed.ncbi.nlm.nih.gov/16719566/) before recalling it. Both findings come from people learning texts and word lists, not chess.

[`Practice`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/teach/Practice.kt) keeps up to three clear mistakes from each game that ends or gives way to a new one. A mistake is clear when the analyst is sure of it, the game was still open and the coach can name a habit that would have helped. The worst come first, and different habits before the same one twice. A move that was taken back counts too. Home then offers up to five positions at a time. Each returns after a day, then after 3, 7 and 21 days, and is done once solved after the last pause. Only a first try without a hint, on a day the position was due, counts as solved. A miss or a hint starts the pauses again. There are no scores, streaks or reminders, and no level is inferred (concept Section 15.3).

A try gets the same assessment as a move in a game, and any good move solves the position. The coach then answers in terms of the old mistake: what the new move does about the idea that mistake allowed or about my strong reply to it, or that the missed win is found. The claim, [`ImprovesOn`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/evidence/Claims.kt), carries what was wrong with the old move, and [`Improvement`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/evidence/Improvement.kt) works out from the board what the new one does about it. When the board alone does not show why my idea stopped working, one more search plays it again after the new move: "If I try b2 now, you can take my bishop with Kxc2." The verifier builds the claim again from its own evidence and drops it when anything differs. After a weaker try the coach says what is still wrong or what I could answer. The stronger move, its arrow and the comparison wait until the player has found it or asks for the answer. The panel also leaves out what my last move changed, because noticing that is part of the task.

A lesson is only learned when it helps in a position the player has not seen. Under the habit that the review picks, the player can therefore try it in three new positions. Practicing with varied examples [carries over to new ones better](https://pubmed.ncbi.nlm.nih.gov/29265856/) than repeating a single example; that study was about facts and concepts, not chess. [`NewPositions`](../coach/src/main/kotlin/ch/lkmc/chessandcocoa/coach/teach/NewPositions.kt) holds 306 of them for 14 habits, taken from Lichess puzzles and random king and pawn endings by the [harness](experiments/2026-12-24-new-positions.md). They are practice cards like the player's own mistakes, so judging and explaining work the same way, but they are not kept for another day, and the habit stays in view, because the player came to practice it. A game always gets the same three. The button stays away for habits without positions, such as bringing pieces out, where no single move decides.

Practice runs in a second `GameSession` without a game store, so it never touches the game in progress. [`PracticeBook`](../app/src/main/kotlin/ch/lkmc/chessandcocoa/session/PracticeBook.kt) owns the positions and writes them to one file in the app's private storage. Turning off **Bring back your mistakes** deletes them.

### Interface

The standard board and promotion chooser use porcelain and espresso ceramic
pieces in an elevated three-quarter view. Cool white porcelain, pearl-grey
shadows and clear edges distinguish the light pieces from the warm squares.
Their bases sit near the bottom of each square, with taller pieces extending
slightly above it. Pieces draw from back to front in either orientation;
the top rank uses the frame's headroom to keep silhouettes whole.
High-contrast boards and their promotion chooser, miniature boards and small
side selectors keep the original vector silhouettes. The steam-knight mark appears
on the home and about screens and the launcher. Piece source artwork, generation
prompts and asset rebuild commands are in
[`media-sources/ARTWORK.md`](../media-sources/ARTWORK.md).

The visual direction (concept Section 4.5) is "evening study": cream paper and cocoa ink by day, deep cocoa surfaces in the evening, following the system setting. All Compose colour lives in [`ui/theme`](../app/src/main/kotlin/ch/lkmc/chessandcocoa/ui/theme/Color.kt): every Material 3 role is set in both themes, and board and mark colours sit in `CocoaColors`. The window background in `res/values*/colors.xml` repeats the paper tone, because the platform theme cannot read Compose colours. Four accents carry fixed meanings: sage for guidance (selection, legal moves, "Show me why"), honey for the last move and hints, terracotta for check and serious news, and mulberry for teaching targets and threats. Fraunces sets headings and Atkinson Hyperlegible Next, drawn for low-vision readers, sets body text and notation.

The board's size depends only on the window, so coaching never moves it. During the player's turn, tapping any piece selects it and shows its attackers and defenders in the panel and on the board. Reading these relationships does not count as a hint. Landscape and wide, near-square windows place coaching beside the board; tall windows stack it below. A board position setting places the board on the left (the default) or the right in those layouts. A note on a weaker move holds everything about it: the idea's name, the reason, the habit, "Show me why" and the comparison with the coach's choice, marked with the same dashed arrow as on the board. Other moves keep the comparison as a line of its own. Tapping feedback or "Show me why" replays its evidence on the main board, under a sage frame and a banner saying the game is unchanged; Back to game or system Back restores play. Piece marks follow their participants through captures; arrows and text describe the next move. An exposed-piece explanation can compare the capture with a stronger alternative that enables a recapture, checked on both branches and labeled as conditional. The review opens with the one habit that would have helped most, as long as a clear mistake or two smaller ones point to it, and offers another try at each clear mistake. The last move slides into place only when the shown position advanced by exactly one move within the same line. Screen readers reach the status, coaching and actions before the board's 64 labelled squares.

## 5. Measured results

The harness plays the real coach pipeline against a weakened-Stockfish learner proxy (not a model of people). The [four-family comparison](experiments/2026-10-16-open-file-results.md), before Gentle was weakened, found:

- Policy identity held in all 304 re-run probe branches (E2).
- Plans introduce or decide 13 to 19% of eligible moves, below the review's 30% threshold (E1). Specificity meets its target for Gentle only.
- Median plan events shown per game: 1.5 (Gentle), 2.0 (Steady), 1.0 (Keen); the E3 threshold is 2.
- The open-file family was chosen on three Gentle decisions, none for Steady and one for Keen. Its contribution remains small.
- Phone latency is unmeasured: the numbers are desktop numbers.

The [Gentle strength reduction](experiments/2026-10-16-gentle-calibration.md) then changed its result against the same proxy from 16 wins out of 16 to 3 wins and 13 losses. Median plan feedback increased to 2 events per game and all 89 replayed branches matched. Plan influence remains below target and episodes break sooner. Human beginner suitability still needs feedback.

Letting Gentle [test two plans per decision](experiments/2026-10-18-gentle-two-plans.md) raised plan moves from 5.0% to 6.3% of its decisions and dropped specificity below target, so it still tests one.

[Reasons instead of grades](experiments/2026-12-23-explanations.md) measured feedback on real moves by players rated below 1300. On 300 moves that were not used to write the rules, the share of weak moves with a concrete reason rose from 22% to 54%, and 66% among the notes shown. An independent script confirmed every sentence of these notes on the board, and all but 8 of 5,942 about the mistakes that lead into 1,680 puzzles. When the clear mistakes among the moves were practiced, the coach commented on all but 7 of 105 tries that fell short and never named the stronger move. Whether players learn more from the notes or from practice is untested.

[New positions for a lesson](experiments/2026-12-24-new-positions.md) describes how the 306 positions were chosen and checked. A deeper search agrees with 304 of the answers and with every mistake, and a separate script confirms all 409 sentences the coach says about the best moves. They cover 169 of 180 habits named in notes on real games. Whether they help is untested.

[Winning won games](experiments/2026-12-24-endings.md) found that players below 1300 who are a rook or more ahead win 79% of their games, and that 14 of 117 games against a lone king ended in stalemate. A simulated player who picks random safe moves checkmates with a single queen in 3 of 40 games, and in 39 when it answers the coach's questions. How people do with them is untested.

## 6. Requirement traceability

| Req. | Where | Test |
|---|---|---|
| R1 plans influence moves | `MoveSelector` chooses plan-policy moves; `planRole` and the plan-free counterfactual are recorded | `DecisionTest.ablationMatchesTheRecordedCounterfactual`, harness E1 |
| R2 intention recorded before the reply | `DecisionRecord` frozen at decision time; plan revisions are append-only | `CoachGameTest` (earlier records never change) |
| R3 quality independent of plan effect | Separate `QualityAssessment` and `PlanImpactAssessment` | `ScholarFixtureTest` (`Qh4` stops the threat, still a blunder) |
| R4 plans as goals with dependencies | `PlanTemplate`, `PlanInstance`, `DependencyState`, lifecycle statuses | `PlanTemplateTest` |
| R5 claims backed by positions or analysis | Typed claims with continuations; `ClaimVerifier` | `ScholarFixtureTest.everyDisplayedClaimReplaysFromItsOwnState`, `ExplanationTest.aClaimWithAChangedReasonIsRejected`, `CoachGameTest` |
| R6 policy tests versus first-move tests | `PlanProbe` applies the plan policy after each reply | `DecisionTest.liveAndSimulatedPolicyMovesAgree`, harness E2 |
| R7 continuity and narrated transitions | `Planner.revalidate`, transitions in records, `PlanTransitionClaim`, review episodes | `PlanTemplateTest.revalidationClosesAnEpisodeWhoseKingMovedAway` |
| R8 abstain without support | Claims without evidence are not built or are dropped by the verifier | `CoachGameTest` |
| R9 analyst independent of difficulty | `AnalystBudgets` versus `Difficulty.selectionNodes` | `CoachGameTest.thePlayersMateBlunderGetsTheSameAssessmentOnGentleAndKeen` |
| R10 learning through play | Untimed games, nonmodal cards, hints and "Show me why" on demand; practice from the player's own games and in new positions | Screenshot tests, `PracticeTest`, `PracticeSessionTest`, `NewPositionsTest` |
| R11 results tied to a revision | `GameRecord.revision`; the session drops stale results and cancelled jobs | `GameSessionTest.aTakebackDiscardsTheOpponentsStaleAnswer` |
| R12 test correctness and faithfulness | Perft and python-chess fixtures, fixture tests, decision invariants, harness | All suites |
| R13 cozy behaviour | No clock, no nagging, explicit takeback, resume, review; practice waits on the home screen and can be turned off | `GameSessionTest`, `AppTest`, screenshots |
| R14 readable and accessible | Every square is a labelled button with state text; marks use shapes; no sound or motion needed | Screenshot tests use the accessibility labels to play |
| R15 warmth separate from judgment | Wording only renders claims; tone never changes a claim | `ScholarFixtureTest` exact wording check |

## 7. Open items

- **Phone latency, battery and heat** (E4) need real devices. Budgets live in `AnalystBudgets` and `Difficulty`.
- **Learner pilot** (E5) and Maia-2 replies (E2, E3) were not run. The choice of positions for practice, their pauses and the effect of the new positions are untested too.
- **Licensing review**: qualified review of the ODbL question for Stockfish's network before public release (concept Section 14.4).
- **Naming clearance** for "Chess & Cocoa" before public release.
- **Translations**: UI strings are resources; the coach's templates are English only.
- **Difficulty calibration**: the three profiles are hypotheses, not measured Elo.
