# Third-party notices

The Modal Ring app uses no third-party libraries: it is written in Kotlin on the Android SDK only.
The build uses the Android Gradle Plugin and Kotlin (Apache License 2.0), which are not part of the app.

## Code kept in this repository under its own license

| Folder | Owner | License |
|---|---|---|
| `third_party/edgeimpulse-colmi-r02/` (ring.py, with local changes listed in CHANGES_LOCAL.md) | Edge Impulse Inc. | The Clear BSD License, in that folder's LICENSE file |

The repository's LICENSE does not cover that folder; its own license does.

## Sources read, no code copied

| Source | License | Used for |
|---|---|---|
| tahnok/colmi_r02_client (https://github.com/tahnok/colmi_r02_client) | MIT | Ring packet format and commands. |
| edgeimpulse/example-data-collection-colmi-r02 (https://github.com/edgeimpulse/example-data-collection-colmi-r02) | The Clear BSD License | Raw-sensor stream commands. |
| DevanMetz/colmi-r12-zwift (https://github.com/DevanMetz/colmi-r12-zwift) | MIT | Firmware image layout and update frames. |

## Ring firmware

The ring maker's stock firmware and every image the patch builders make from it contain the maker's code. They are
not in this repository (`*.bin` is ignored) and are not covered by its license. COLMI and QRing are names of their
owners; this project is not made, checked or endorsed by them.
