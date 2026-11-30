# Contributing to Modal Ring

Thank you for helping. Before you push or open a pull request:

1. Read [LICENSE](LICENSE), Section 6 (Contributions). By contributing, you keep the copyright in your contribution,
   you are credited for it, and you give the owner the license described there. Say so in your pull request:
   "I agree to LICENSE Section 6." A pull request without it is not merged.
2. Add only your own work, or material by others whose source and license you name. Its license must allow it to
   ship with Modal Ring. List it in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and copy that file to
   `app/src/main/res/raw/third_party_notices.md` (NoticesTest checks the copy).
3. In your pull request, give the name you want to be credited by and one line on what you added. The owner adds
   you to [CONTRIBUTORS.md](CONTRIBUTORS.md) when your first contribution is accepted.
4. Work on your own branch and open a pull request, also if you have write access. The owner merges into `main`.
   GitHub enforces this: only the owner can push to or merge into `main`, and it cannot be force-pushed or deleted.
5. Run the JVM tests (`./gradlew testDebugUnitTest`, on Windows `.\gradlew testDebugUnitTest`) and keep them
   passing.
6. Never commit a firmware image (`*.bin`), a signing key or a password.

Material you mark "not a contribution" (for example code in an issue meant only as an example) is not a contribution.
The owner decides which contributions are accepted.
