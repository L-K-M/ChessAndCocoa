# Chess & Cocoa

> [!IMPORTANT]
> LLM disclosure: This codebase was written with substantial help from large language models: AI coding agents working from the [`AGENTS.md`](AGENTS.md) brief in this repo.

**Latest release:** v<!-- version -->0.2.2<!-- /version --> · [Download](https://github.com/L-K-M/ChessAndCocoa/releases/latest)

*A cozy chess teaching app for Android and iOS.* Play a game. Understand the moves.

The computer opponent pursues explicit, testable plans: attacking a square only your king defends, winning a weak piece, escorting a passed pawn, or using an open file to reach a pawn. It records each intention before you reply, and after your move tells you how your move affected it: whether you stopped the plan, only delayed it, or let it through. An independent Stockfish analysis judges the quality of every move separately, so stopping a plan never makes a bad move look good.

| Home | Feedback on a move | Game over |
|---|---|---|
| ![Home](docs/screenshots/home.png) | ![Game](docs/screenshots/game.png) | ![Game over](docs/screenshots/game-over.png) |

## What it does

- **Untimed games** against three opponents: Gentle, Steady and Keen. No clock, no streaks, no nagging.
- **Read the position.** The coach asks a question about the board, explains what the last two moves changed and compares material. Tap a piece to see its attackers and defenders. Choose Quiet to keep only serious feedback.
- **Reasons, not grades.** When a move goes wrong, the coach says what it lost, allowed or missed, what let that happen, and what the better move does about it. The note names the idea, such as a fork or an unguarded piece, and ends with a habit to take into the next game.
- **Compare your last move.** A dashed arrow shows what the coach would have played on your previous turn. Tap **Compare** to see both moves from the same starting position. Step through the actual reply or a possible continuation. When the moves match, **Replay** shows the exchange.
- **Check a destination.** Select one of your pieces. A cross beside a legal move means the opponent could capture that piece after it moves. The panel shows an example and a possible recapture. A trade can still be worth making.
- **Show me why** replays the evidence on the board without changing the game.
- **Honest intentions**: the opponent reveals its plan only after your move touched it, and never claims a trap it did not record beforehand.
- **Hints on request** progress from a threat to an idea to a suggested move. Explore moves lets you play through sample replies and compare a second candidate when available. The review counts moves played with a hint as assisted.
- **Practice your own mistakes.** Positions where you went wrong come back a day later, then after longer pauses. Look for a better move: the coach says what yours does about the old problem or what is still wrong, and shows the stronger move only when you ask.
- **Takebacks, save and resume**, with the opponent's recorded plans restored exactly.
- **A short review** that opens with one habit to work on. Try the key moments again, and see the opponent's plans and any easier moves it chose on purpose.
- **Fully offline**. Stockfish 19 runs inside the app.

| [Reading the opening](docs/screenshots/position.png) | [Comparing moves](docs/screenshots/candidate-moves.png) | [Exploring a reply](docs/screenshots/candidate-reply.png) |
|---|---|---|
| ![A goal after e4 e5](docs/screenshots/position.png) | ![What Nf3 and Nc3 accomplish](docs/screenshots/candidate-moves.png) | ![One possible reply to Nc3](docs/screenshots/candidate-reply.png) |

| [Coach’s choice](docs/screenshots/last-choice.png) | [Compare from the same position](docs/screenshots/compare-start.png) | [Check a destination](docs/screenshots/capture-warning.png) |
|---|---|---|
| ![A dashed arrow suggests f3 instead of a3](docs/screenshots/last-choice.png) | ![Compare a3 with f3, which defends the pawn on e4](docs/screenshots/compare-start.png) | ![Selecting the e2 pawn shows how dxe4 and fxe4 could follow e4](docs/screenshots/capture-warning.png) |

| [Practice](docs/screenshots/practice.png) | [Find a better move](docs/screenshots/practice-solved.png) | [Review the game](docs/screenshots/review-lesson.png) |
|---|---|---|
| ![A position from an earlier game, with the task to find a better move](docs/screenshots/practice.png) | ![The coach says what the better move does about the old mistake](docs/screenshots/practice-solved.png) | ![The review opens with what to work on and offers another try](docs/screenshots/review-lesson.png) |

## Building

For iPhone and iPad, see the [iOS build and test guide](ios/README.md).

### Android

Requirements: JDK 17 or newer, the Android SDK with NDK 28.2 and CMake 3.22 (versions in [`gradle/libs.versions.toml`](gradle/libs.versions.toml)).

```sh
scripts/build.sh            # release APK (arm64) into dist/
scripts/build.sh --debug    # debug APK (arm64 + x86_64 for the emulator)
```

The first build downloads Stockfish's ~100 MB network and verifies it by hash ([`scripts/fetch-nnue.sh`](scripts/fetch-nnue.sh)). Tests and the research harness use a desktop Stockfish built from the same vendored sources:

```sh
scripts/build-stockfish-host.sh
./gradlew test testDebugUnitTest lintDebug
./gradlew :harness:run --args="--games 12 --difficulty STEADY"
```

## Documents

- [`chess_and_cocoa_concept.md`](chess_and_cocoa_concept.md): the product concept and design brief.
- [`chess_and_cocoa_concept_review.md`](chess_and_cocoa_concept_review.md): the independent review it was revised against.
- [`docs/DESIGN.md`](docs/DESIGN.md): how the code implements the brief, with requirement traceability.
- [`docs/experiments/`](docs/experiments/2026-10-16-gentle-calibration.md): results of the decision experiments and difficulty checks.

## License

Chess & Cocoa is free software under the GNU General Public License, version 3 or later; see [LICENSE](LICENSE). It includes Stockfish 19 (GPL-3.0-or-later, [`third_party/stockfish/`](third_party/stockfish/PROVENANCE.md)), whose network was trained on Leela Chess Zero data under the Open Database License, the cburnett chess pieces (GPL-2.0-or-later), the Fraunces and Atkinson Hyperlegible Next fonts (SIL Open Font License 1.1), and AndroidX, Jetpack Compose and Kotlin libraries (Apache License 2.0). Full notices: [`legal/THIRD_PARTY_NOTICES.md`](legal/THIRD_PARTY_NOTICES.md). The APK carries them and the GPL text under About & licenses, plus the list of bundled libraries as `assets/app/cash/licensee/artifacts.json`.
