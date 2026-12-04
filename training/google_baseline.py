"""Compares the transport tree with Google's Activity Recognition, on the same labeled frames.

    python training/google_baseline.py C:/path/to/sessions

Reads each session's frames.csv, labels.csv and activity.csv (Google's estimates, logged as a
baseline only) and writes training/results/google.md, google_matrix.png and tree_live_matrix.png. Run train.py first:
it trains the trees this script compares against.
"""
import os
import sys

import numpy as np
import pandas as pd

from events import event_scores
from frames import LABELS, feature_columns, read_all
from smoothing import majority
from train import RESULTS, leave_session_out, matrix_markdown, plot_matrix, scores, smoothed, table

# Google's activity names, mapped onto ours. Anything else (TILTING, UNKNOWN, ON_BICYCLE) is not
# an answer to our question.
GOOGLE_TO_OURS = {"STILL": "still", "WALKING": "walking", "ON_FOOT": "walking", "RUNNING": "walking",
                  "IN_VEHICLE": "driving"}
NONE = "none"


def google_estimates(folder: str) -> tuple[np.ndarray, np.ndarray]:
    """Times and modes of Google's estimates in one session, in time order.

    The mode is the most confident candidate that maps onto still, walking or driving; if none
    does, the estimate counts as no answer (and as wrong, since the tree always answers)."""
    path = os.path.join(folder, "activity.csv")
    if not os.path.isfile(path):
        return np.array([], dtype=np.int64), np.array([], dtype=object)
    rows = pd.read_csv(path).dropna(subset=["confidence"])
    rows["mode"] = rows["activity"].map(GOOGLE_TO_OURS)
    times, modes = [], []
    for t, estimate in rows.groupby("timestamp_ns", sort=True):
        usable = estimate.dropna(subset=["mode"])
        times.append(int(t))
        modes.append(usable.loc[usable["confidence"].idxmax(), "mode"] if len(usable) else NONE)
    return np.array(times, dtype=np.int64), np.array(modes, dtype=object)


def google_at(frames: pd.DataFrame, sessions_root: str) -> pd.Series:
    """Google's mode for each frame: its latest estimate at the frame's middle.

    Google reports only when its answer changes, so each estimate holds until the next one."""
    result = pd.Series(NONE, index=frames.index, dtype=object)
    for session, s in frames.groupby("session"):
        times, modes = google_estimates(os.path.join(sessions_root, session))
        if len(times) == 0:
            continue
        middle = ((s["timestamp_ns"] + s["end_ns"]) // 2).to_numpy()
        latest = np.searchsorted(times, middle, side="right") - 1
        result[s.index] = np.where(latest >= 0, modes[np.clip(latest, 0, None)], NONE)
    return result


def live(frames: pd.DataFrame, column: str) -> pd.Series:
    """[column] smoothed by the majority vote only: what the phone knows at the moment."""
    result = pd.Series(index=frames.index, dtype=object)
    for _, s in frames[frames[column].notna()].groupby("session"):
        s = s.sort_values("timestamp_ns")
        result[s.index] = majority(s["timestamp_ns"].tolist(), s[column].tolist())
    return result


def main(sessions_root: str):
    frames = read_all(sessions_root)
    # The same frames train.py scores: labeled, with the 25-50 Hz band measured.
    used = frames["label"].notna() & frames["acc_band_25_50"].notna()
    labeled = frames[used]
    frames["tree"] = leave_session_out(labeled, frames, feature_columns(frames, with_gyro=False))
    frames["tree_live"] = live(frames, "tree")
    frames["tree_smoothed"] = smoothed(frames, "tree")
    frames["google"] = google_at(frames, sessions_root)
    scored = frames[used]

    rows, results = {}, {}
    for name, column in [("Google Activity Recognition", "google"), ("tree, live (majority vote)", "tree_live"),
                         ("tree, fully smoothed", "tree_smoothed"), ("tree, per frame", "tree")]:
        r = scores(scored["label"], scored[column])
        results[column] = r
        f1 = r["per_class"]["F1"]
        rows[name] = {"accuracy": r["accuracy"], "macro F1": r["macro_f1"],
                      "still F1": f1["still"], "walking F1": f1["walking"], "driving F1": f1["driving"]}
    no_answer = float(np.mean(scored["google"] == NONE))

    plot_matrix(results["google"]["matrix"], "Google Activity Recognition", os.path.join(RESULTS, "google_matrix.png"))
    plot_matrix(results["tree_live"]["matrix"], "WanderLog tree, live", os.path.join(RESULTS, "tree_live_matrix.png"))
    events_google = event_scores(frames.assign(label=frames["label"].where(used)), "google")
    events_live = event_scores(frames.loc[frames["tree_live"].notna()].assign(label=frames["label"].where(used)), "tree_live")
    per_session = scored.groupby("session").apply(lambda s: pd.Series({
        "frames": len(s),
        "google": np.mean(s["label"] == s["google"]),
        "google no answer": np.mean(s["google"] == NONE),
        "tree live": np.mean(s["label"] == s["tree_live"]),
    }), include_groups=False)

    with open(os.path.join(RESULTS, "google.md"), "w", encoding="utf-8") as out:
        out.write("# Transport tree against Google's Activity Recognition\n\n"
                  "Generated by `training/google_baseline.py`. The same "
                  f"{len(scored)} labeled frames from {scored['session'].nunique()} sessions as `report.md`; "
                  "the tree is scored leave-session-out. Google's mode at a frame is its latest estimate "
                  "at the frame's middle (its most confident still/walking/driving candidate); "
                  f"no usable answer counts as wrong ({no_answer:.1%} of frames).\n\n"
                  "Google answers live, so the fair comparison is the tree with the majority vote only; "
                  "full smoothing uses up to 2 minutes of the future.\n\n")
        out.write(table(pd.DataFrame(rows).T) + "\n\n## Google: confusion matrix\n\n")
        out.write(matrix_markdown(results["google"]["matrix"]) +
                  "\n\nRows: true mode. Frames with no usable answer are in no column.\n\n")
        out.write("## Events\n\nGoogle:\n\n" + table(events_google) + "\n\nTree, live:\n\n" + table(events_live) + "\n\n")
        out.write("## Per session (accuracy)\n\n" + table(per_session) + "\n")
    print(open(os.path.join(RESULTS, "google.md"), encoding="utf-8").read())


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
