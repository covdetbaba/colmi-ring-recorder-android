# Third-party notices

The Modal Ring app is written in Kotlin on the Android SDK. The only third-party code inside the app (APK) is the
Kotlin standard library, which every Kotlin app carries, and the JetBrains Java Annotations that it brings in. The
build tools (Android Gradle Plugin, Kotlin compiler, Gradle) and the test libraries are not part of the app.

Modal Ring builds on the published work of the authors below. Their work remains theirs, under their own licenses.
Keep these credits in every copy and fork (LICENSE, Sections 2 and 4).

## Code kept in this repository under its own license

| Folder | Author | License |
|---|---|---|
| `third_party/edgeimpulse-colmi-r02/` (ring.py, with local changes listed in CHANGES_LOCAL.md) | Edge Impulse Inc., Copyright (c) 2025 EdgeImpulse Inc. | The Clear BSD License, in that folder's LICENSE file |

The repository's LICENSE does not cover that folder. Its own license does. The Gradle wrapper files below also keep
their own license.

## Related work: sources read (no code from them is in the app or in the files the LICENSE covers)

| Source | Author | License | Used for |
|---|---|---|---|
| colmi_r02_client (https://github.com/tahnok/colmi_r02_client) | Wesley Ellis (tahnok), Copyright (c) 2024 Wesley Ellis | MIT | Ring packet format and commands. |
| example-data-collection-colmi-r02 (https://github.com/edgeimpulse/example-data-collection-colmi-r02) | Edge Impulse Inc., Copyright (c) 2025 EdgeImpulse Inc. | The Clear BSD License | Raw-sensor stream commands. |
| colmi-r12-zwift (https://github.com/DevanMetz/colmi-r12-zwift) | Devan Metz, Copyright (c) 2026 Devan Metz | MIT | Firmware image layout and update frames. |
| ATC_RF03_Ring (https://github.com/atc1441/ATC_RF03_Ring) | atc1441 | GNU GPL v3.0 | Findings on the ring firmware. Its issue 24 showed that the raw-sensor rate is set inside the firmware. In that issue, halsbox found the byte that sets this rate in the R02 firmware. |

## Code inside the app or in this repository under its own license

| Component | Author | License | Where |
|---|---|---|---|
| Kotlin standard library 1.9.24 | JetBrains s.r.o. and Kotlin Programming Language contributors | Apache License 2.0 | Built into every copy of the app |
| JetBrains Java Annotations 13.0 (`org.jetbrains:annotations`, https://github.com/JetBrains/java-annotations) | JetBrains s.r.o. | Apache License 2.0 | Built into every copy of the app, brought in by the Kotlin standard library |
| Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) | The Gradle authors | Apache License 2.0 | This repository, to run the build |

## Tools installed separately (not in this repository)

| Tool | Author | License | Used by |
|---|---|---|---|
| bleak (https://github.com/hbldh/bleak) | Henrik Blidh, Copyright (c) 2020 Henrik Blidh | MIT | `pc/colmi_accel.py` (`pc/requirements.txt`) and `third_party/edgeimpulse-colmi-r02/ring.py` |
| Capstone (https://github.com/capstone-engine/capstone) | Nguyen Anh Quynh, Copyright (c) 2013 COSEINC | BSD 3-Clause | `firmware/disasm.py` and the stage builders (`firmware/requirements.txt`) |
| matplotlib (https://github.com/matplotlib/matplotlib) | The Matplotlib Development Team, Copyright (c) 2012- Matplotlib Development Team (first versions by John D. Hunter) | Matplotlib License (based on the PSF License) | `tools/plot_rates.py`, and `--plot` in `third_party/edgeimpulse-colmi-r02/ring.py` |
| pandas (https://github.com/pandas-dev/pandas) | AQR Capital Management, LLC, Lambda Foundry, Inc. and PyData Development Team, and open source contributors | BSD 3-Clause | `--resample` and `--plot` in `third_party/edgeimpulse-colmi-r02/ring.py` |
| requests (https://github.com/psf/requests) | Kenneth Reitz | Apache License 2.0 | `--ei_upload` in `third_party/edgeimpulse-colmi-r02/ring.py` |

## Libraries Gradle fetches for the JVM tests only (not in the app)

| Library | Author | License | Used by |
|---|---|---|---|
| JUnit 4.13.2 (https://github.com/junit-team/junit4) | The JUnit team (JUnit was created by Erich Gamma and Kent Beck) | Eclipse Public License 1.0 | `testImplementation` in `app/build.gradle.kts` |
| Hamcrest Core 1.3 (https://github.com/hamcrest/JavaHamcrest) | Copyright (c) 2000-2006, www.hamcrest.org | BSD 3-Clause | Brought in by JUnit 4.13.2 |

## Ring firmware

The ring maker's stock firmware and every image the patch builders make from it contain the maker's code. They are
not in this repository (`*.bin` is ignored) and are not covered by its license. COLMI and QRing are names of their
owners. This project is not made, checked or endorsed by them.

## Apache License 2.0 text (Kotlin standard library, JetBrains Java Annotations, Gradle wrapper)

Apache License

Version 2.0, January 2004

http://www.apache.org/licenses/

TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

1. Definitions.

"License" shall mean the terms and conditions for use, reproduction,
and distribution as defined by Sections 1 through 9 of this document.

"Licensor" shall mean the copyright owner or entity authorized by
the copyright owner that is granting the License.

"Legal Entity" shall mean the union of the acting entity and all
other entities that control, are controlled by, or are under common
control with that entity. For the purposes of this definition,
"control" means (i) the power, direct or indirect, to cause the
direction or management of such entity, whether by contract or
otherwise, or (ii) ownership of fifty percent (50%) or more of the
outstanding shares, or (iii) beneficial ownership of such entity.

"You" (or "Your") shall mean an individual or Legal Entity
exercising permissions granted by this License.

"Source" form shall mean the preferred form for making modifications,
including but not limited to software source code, documentation
source, and configuration files.

"Object" form shall mean any form resulting from mechanical
transformation or translation of a Source form, including but
not limited to compiled object code, generated documentation,
and conversions to other media types.

"Work" shall mean the work of authorship, whether in Source or
Object form, made available under the License, as indicated by a
copyright notice that is included in or attached to the work
(an example is provided in the Appendix below).

"Derivative Works" shall mean any work, whether in Source or Object
form, that is based on (or derived from) the Work and for which the
editorial revisions, annotations, elaborations, or other modifications
represent, as a whole, an original work of authorship. For the purposes
of this License, Derivative Works shall not include works that remain
separable from, or merely link (or bind by name) to the interfaces of,
the Work and Derivative Works thereof.

"Contribution" shall mean any work of authorship, including
the original version of the Work and any modifications or additions
to that Work or Derivative Works thereof, that is intentionally
submitted to Licensor for inclusion in the Work by the copyright owner
or by an individual or Legal Entity authorized to submit on behalf of
the copyright owner. For the purposes of this definition, "submitted"
means any form of electronic, verbal, or written communication sent
to the Licensor or its representatives, including but not limited to
communication on electronic mailing lists, source code control systems,
and issue tracking systems that are managed by, or on behalf of, the
Licensor for the purpose of discussing and improving the Work, but
excluding communication that is conspicuously marked or otherwise
designated in writing by the copyright owner as "Not a Contribution."

"Contributor" shall mean Licensor and any individual or Legal Entity
on behalf of whom a Contribution has been received by Licensor and
subsequently incorporated within the Work.

2. Grant of Copyright License. Subject to the terms and conditions of
this License, each Contributor hereby grants to You a perpetual,
worldwide, non-exclusive, no-charge, royalty-free, irrevocable
copyright license to reproduce, prepare Derivative Works of,
publicly display, publicly perform, sublicense, and distribute the
Work and such Derivative Works in Source or Object form.

3. Grant of Patent License. Subject to the terms and conditions of
this License, each Contributor hereby grants to You a perpetual,
worldwide, non-exclusive, no-charge, royalty-free, irrevocable
(except as stated in this section) patent license to make, have made,
use, offer to sell, sell, import, and otherwise transfer the Work,
where such license applies only to those patent claims licensable
by such Contributor that are necessarily infringed by their
Contribution(s) alone or by combination of their Contribution(s)
with the Work to which such Contribution(s) was submitted. If You
institute patent litigation against any entity (including a
cross-claim or counterclaim in a lawsuit) alleging that the Work
or a Contribution incorporated within the Work constitutes direct
or contributory patent infringement, then any patent licenses
granted to You under this License for that Work shall terminate
as of the date such litigation is filed.

4. Redistribution. You may reproduce and distribute copies of the
Work or Derivative Works thereof in any medium, with or without
modifications, and in Source or Object form, provided that You
meet the following conditions:

(a) You must give any other recipients of the Work or
Derivative Works a copy of this License; and

(b) You must cause any modified files to carry prominent notices
stating that You changed the files; and

(c) You must retain, in the Source form of any Derivative Works
that You distribute, all copyright, patent, trademark, and
attribution notices from the Source form of the Work,
excluding those notices that do not pertain to any part of
the Derivative Works; and

(d) If the Work includes a "NOTICE" text file as part of its
distribution, then any Derivative Works that You distribute must
include a readable copy of the attribution notices contained
within such NOTICE file, excluding those notices that do not
pertain to any part of the Derivative Works, in at least one
of the following places: within a NOTICE text file distributed
as part of the Derivative Works; within the Source form or
documentation, if provided along with the Derivative Works; or,
within a display generated by the Derivative Works, if and
wherever such third-party notices normally appear. The contents
of the NOTICE file are for informational purposes only and
do not modify the License. You may add Your own attribution
notices within Derivative Works that You distribute, alongside
or as an addendum to the NOTICE text from the Work, provided
that such additional attribution notices cannot be construed
as modifying the License.

You may add Your own copyright statement to Your modifications and
may provide additional or different license terms and conditions
for use, reproduction, or distribution of Your modifications, or
for any such Derivative Works as a whole, provided Your use,
reproduction, and distribution of the Work otherwise complies with
the conditions stated in this License.

5. Submission of Contributions. Unless You explicitly state otherwise,
any Contribution intentionally submitted for inclusion in the Work
by You to the Licensor shall be under the terms and conditions of
this License, without any additional terms or conditions.
Notwithstanding the above, nothing herein shall supersede or modify
the terms of any separate license agreement you may have executed
with Licensor regarding such Contributions.

6. Trademarks. This License does not grant permission to use the trade
names, trademarks, service marks, or product names of the Licensor,
except as required for reasonable and customary use in describing the
origin of the Work and reproducing the content of the NOTICE file.

7. Disclaimer of Warranty. Unless required by applicable law or
agreed to in writing, Licensor provides the Work (and each
Contributor provides its Contributions) on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
implied, including, without limitation, any warranties or conditions
of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
PARTICULAR PURPOSE. You are solely responsible for determining the
appropriateness of using or redistributing the Work and assume any
risks associated with Your exercise of permissions under this License.

8. Limitation of Liability. In no event and under no legal theory,
whether in tort (including negligence), contract, or otherwise,
unless required by applicable law (such as deliberate and grossly
negligent acts) or agreed to in writing, shall any Contributor be
liable to You for damages, including any direct, indirect, special,
incidental, or consequential damages of any character arising as a
result of this License or out of the use or inability to use the
Work (including but not limited to damages for loss of goodwill,
work stoppage, computer failure or malfunction, or any and all
other commercial damages or losses), even if such Contributor
has been advised of the possibility of such damages.

9. Accepting Warranty or Additional Liability. While redistributing
the Work or Derivative Works thereof, You may choose to offer,
and charge a fee for, acceptance of support, warranty, indemnity,
or other liability obligations and/or rights consistent with this
License. However, in accepting such obligations, You may act only
on Your own behalf and on Your sole responsibility, not on behalf
of any other Contributor, and only if You agree to indemnify,
defend, and hold each Contributor harmless for any liability
incurred by, or claims asserted against, such Contributor by reason
of your accepting any such warranty or additional liability.

END OF TERMS AND CONDITIONS
