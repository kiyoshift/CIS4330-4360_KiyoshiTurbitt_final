"""Reads the frames the app's Kotlin code exported and joins the manual labels to them.

Each session folder (copied off the phone) holds frames.csv, written by ExportFrames, and
labels.csv, written by the logger. Nothing here invents data: a frame gets a label only if it
lies entirely inside one labeled stretch.
"""
import os

import pandas as pd

# Frames this close to a label switch, Start or Stop are left out: that is the phone being
# handled, not travel.
SWITCH_MARGIN_S = 10

LABELS = ["still", "walking", "driving"]


def label_spans(labels: pd.DataFrame, session_end_ns: int):
    """(label, start_ns, end_ns) for each labeled stretch. A START with no END (the app was
    killed) runs to the end of the session. Gaps between stretches (schema 1) stay unlabeled."""
    spans, open_starts = [], {}
    for row in labels.itertuples():
        if row.event == "START":
            open_starts[row.label] = row.timestamp_ns
        elif row.event == "END" and row.label in open_starts:
            spans.append((row.label, open_starts.pop(row.label), row.timestamp_ns))
    spans += [(label, start, session_end_ns) for label, start in open_starts.items()]
    return spans


def read_session(folder: str) -> pd.DataFrame | None:
    """The frames of one session with a `label` column (None near switches or unlabeled)."""
    frames_path = os.path.join(folder, "frames.csv")
    labels_path = os.path.join(folder, "labels.csv")
    if not (os.path.isfile(frames_path) and os.path.isfile(labels_path)):
        return None
    frames = pd.read_csv(frames_path)
    # A killed process can leave a cut-off last line: drop rows that did not parse fully.
    frames = frames.dropna(subset=["end_ns"])
    labels = pd.read_csv(labels_path).dropna(subset=["event"])
    if frames.empty:
        return None
    margin = SWITCH_MARGIN_S * 1_000_000_000
    spans = label_spans(labels, int(frames["end_ns"].max()))

    def label_of(start, end):
        for label, span_start, span_end in spans:
            if start >= span_start + margin and end <= span_end - margin:
                return label
        return None

    frames["label"] = [label_of(s, e) for s, e in zip(frames["timestamp_ns"], frames["end_ns"])]
    frames["session"] = os.path.basename(folder)
    return frames


def read_all(sessions_root: str) -> pd.DataFrame:
    """Every session's frames, in time order within each session."""
    parts = [read_session(os.path.join(sessions_root, name)) for name in sorted(os.listdir(sessions_root))]
    parts = [p for p in parts if p is not None]
    if not parts:
        raise SystemExit(f"No sessions with frames.csv and labels.csv in {sessions_root}")
    return pd.concat(parts, ignore_index=True)


def feature_columns(frames: pd.DataFrame, with_gyro: bool) -> list[str]:
    """The model's inputs: acc_* only, or acc_* plus gyr_* and the gyro/accel ratio."""
    accel = [c for c in frames.columns if c.startswith("acc_")]
    gyro = [c for c in frames.columns if c.startswith("gyr_")]
    return accel + gyro if with_gyro else accel
