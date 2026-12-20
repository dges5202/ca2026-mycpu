# The best configuration against RSD v1.2.0

`TageWidth4Alu4Slot`, chosen on CoreMark alone and committed in `33d0469` before any of the other programs ran for IPC ([D-115](../../decision.md)). Same programs, flags and code addresses as the `RsdMatched` rows of
[`ipc.csv`](ipc.csv); CoreMark here is pad 0 (mean of the three layouts: 1.2429 against 0.9267, +34.1 %).

| Program | RSD IPC | `RsdMatched` IPC | `TageWidth4Alu4Slot` IPC | vs RSD |
|---|---:|---:|---:|---:|
| dhrystone | 1.3621 | 1.4067 | 2.1652 | +59.0 % |
| coremark | 0.9217 | 0.9588 | 1.2237 | +32.8 % |
| aha-mont64 | 1.2087 | 1.2091 | 1.5269 | +26.3 % |
| crc32 | 1.5704 | 1.4870 | 1.4977 | -4.6 % |
| edn | 1.6232 | 1.6641 | 2.1835 | +34.5 % |
| huffbench | 0.6496 | 0.6694 | 0.8422 | +29.6 % |
| matmult-int | 1.2940 | 1.3119 | 1.4681 | +13.4 % |
| nettle-aes | 1.0360 | 1.1061 | 1.2148 | +17.3 % |
| nettle-sha256 | 0.3786 | 0.3799 | 0.3980 | +5.1 % |
| nsichneu | 0.1487 | 0.1488 | 0.1473 | -1.0 % |
| picojpeg | - | 1.1826 | 1.3338 | |
| qrduino | 0.5869 | 0.6284 | 0.8328 | +41.9 % |
| sglib-combined | 0.4569 | 0.4954 | 0.7132 | +56.1 % |
| slre | 0.9288 | 1.1474 | 1.5795 | +70.0 % |
| statemate | 1.4664 | 1.5351 | 1.8306 | +24.8 % |
| ud | 1.0011 | 1.1199 | 1.1167 | +11.5 % |
| wikisort | - | 0.5179 | 0.5440 | |
| **Embench geo-mean (13)** | 0.8003 | 0.8383 | **0.9870** | **+23.3 %** |

- Faster than RSD on CoreMark, Dhrystone and the Embench geo-mean. Slower on two single Embench programs: crc32 and nsichneu. `RsdMatched` is already behind RSD on crc32 and level on nsichneu.
- picojpeg and wikisort have no RSD side (ROM overflow, D-099) and are not in the mean.
- Embench ran at one code layout (RSD's addresses, D-100), not three.

## An error found by these runs

The first run of huffbench committed other instructions than Spike from commit 285972 on (and retired 2314793 instead of 2317709 instructions). A store that has committed stays in the store queue until the
D$ takes it. If that takes until the ROB has gone round twice, its tag belongs to a younger instruction, and the LSQ matched on the tag only: the younger store overwrote the address and data of the old one.
Now a committed entry does not match. The error was in the LSQ from the start, also in `RsdMatched`, where no program hit it. `LsqSpec` has a test for it that fails without the fix.

After the fix: `RsdMatched` takes the same cycles on all 19 programs; on the chosen configuration only huffbench changed (2644581 to 2751961 cycles). The choice was not affected: the three CoreMark runs of
the chosen configuration take the same cycles.

Checks on the fixed RTL, both configurations: CoreMark (three layouts), Dhrystone and all 15 Embench programs commit the same as Spike, instruction by instruction. `TageWidth4Alu4Slot` passes the 49 co-simulation tests.
The other 19 measured configurations were rebuilt with the fix too: all 57 CoreMark runs take the same cycles as in [`m7-coremark.csv`](m7-coremark.csv), and huffbench commits the same as Spike on all of them.
