r"""
One figure comparing recordings made at different sampling rates.
    python plot_rates.py <out.png> <session folder> [<session folder> ...]
Each session folder is a pulled Documents/Ring_logs/<date_time> folder (phone_runs\...).
Row per session: a 2 s window of x, y, z with every sample marked, and the rate from info.txt.
"""
import csv, os, re, sys
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

out, sessions = sys.argv[1], sys.argv[2:]
fig, axes = plt.subplots(len(sessions), 1, figsize=(10, 2.3 * len(sessions)), squeeze=False)
for ax, ses in zip(axes[:, 0], sessions):
    ring = next(os.path.join(ses, d) for d in sorted(os.listdir(ses)) if os.path.exists(os.path.join(ses, d, "accel.csv")))
    rows = list(csv.DictReader(open(os.path.join(ring, "accel.csv"))))
    info = open(os.path.join(ring, "info.txt"), encoding="utf-8").read()
    seg = max(re.findall(r"segment \d+: .*?, (\d+) samples, ([\d.]+) Hz", info), key=lambda g: int(g[0]))
    nominal = min((12.5, 25, 50, 100), key=lambda r: abs(r - float(seg[1])))   #app 1.4 wrote 12.5 as "13"
    t = [float(r["t_s"]) for r in rows]
    t0 = t[0] + 0.5 * (t[-1] - t[0])
    keep = [i for i, v in enumerate(t) if t0 <= v < t0 + 2.0]
    tt = [t[i] - t0 for i in keep]
    for axis, col in (("x", "C0"), ("y", "C1"), ("z", "C2")):
        v = [float(rows[i][axis + "_g"]) for i in keep]
        m = sum(v) / len(v)
        ax.plot(tt, [1000 * (a - m) for a in v], ".-", color=col, ms=4, lw=0.8, label=f"{axis} (mean {m:+.3f} g)")
    ax.set_title(f"Set to {nominal} Hz: {len(rows)} samples in {t[-1] - t[0]:.1f} s, measured {float(seg[1]):.2f} Hz, "
                 f"{len(keep)} samples in this 2 s window", fontsize=10)
    ax.set_ylabel("mg from mean")
    ax.grid(alpha=0.3)
    ax.legend(loc="right", fontsize=8)
axes[-1, 0].set_xlabel("time in window (s)")
fig.tight_layout()
fig.savefig(out, dpi=110)
print("wrote", out)
