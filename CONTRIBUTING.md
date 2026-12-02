# Contributing to Modal Ring

Contributions to Modal Ring are welcome. The following conditions apply before a change is pushed or a pull request
is opened.

1. The contributor reads Section 6 (Contributions) of the [LICENSE](LICENSE). By contributing, the contributor keeps
   the copyright in the contribution, is credited for it, and grants the owner the license described there. The pull
   request states this agreement with the sentence "I agree to LICENSE Section 6." A pull request without this
   sentence is not merged.
2. A contribution contains only the contributor's own work, or material by others whose source and license the
   contributor names. The license of such material must permit its distribution with Modal Ring. The material is
   listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), and that file is copied to
   `app/src/main/res/raw/third_party_notices.md` (NoticesTest verifies the copy).
3. The pull request gives the name under which the contributor wishes to be credited and a one-line description of
   the addition. The owner adds the contributor to [CONTRIBUTORS.md](CONTRIBUTORS.md) when the contributor's first
   contribution is accepted.
4. The contributor works on their own branch and opens a pull request. Persons with write access may also push to
   `main` and merge into it. GitHub blocks force-pushes to `main` and the deletion of `main`.
5. The contributor runs the Java Virtual Machine (JVM) tests (`./gradlew testDebugUnitTest`, or
   `.\gradlew testDebugUnitTest` on Windows) and ensures that they continue to pass.
6. A firmware image (`*.bin`), a signing key or a password must never be committed.

Material that is marked "not a contribution" (for example, code in an issue intended only as an example) is not a
contribution. The owner decides which contributions are accepted.
