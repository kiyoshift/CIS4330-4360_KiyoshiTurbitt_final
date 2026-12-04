"""Event-based metrics: how well whole stretches of one mode are found, not single frames.

An event is a run of frames with the same mode and no hole over 10 s between them. A true
event comes from the labels; a predicted event from the (smoothed) predictions.
"""
import numpy as np
import pandas as pd

from frames import LABELS
from smoothing import MAX_GAP_NS


def run_ids(starts: np.ndarray, modes: np.ndarray) -> np.ndarray:
    """A number per frame that changes wherever the mode changes or a hole starts."""
    new_run = np.ones(len(modes), dtype=bool)
    new_run[1:] = (modes[1:] != modes[:-1]) | (np.diff(starts) > MAX_GAP_NS)
    return np.cumsum(new_run)


def event_scores(sessions: pd.DataFrame, prediction: str) -> pd.DataFrame:
    """Per mode, from every session's frames (columns session, timestamp_ns, label, [prediction]).

    Frames without a label still split and join predicted events, but are not scored.
    - A true event is found when most of its frames got its mode.
    - A predicted event is right when most of its scored frames really had its mode.
    - Pieces: how many predicted events a true event is broken into on average; 1 is ideal.
    """
    rows = []
    for _, s in sessions.sort_values(["session", "timestamp_ns"]).groupby("session"):
        starts = s["timestamp_ns"].to_numpy()
        predicted = s[prediction].to_numpy()
        s = s.assign(pred_run=run_ids(starts, predicted))
        scored = s[s["label"].notna()]
        scored = scored.assign(true_run=run_ids(scored["timestamp_ns"].to_numpy(), scored["label"].to_numpy()))
        for _, event in scored.groupby("true_run"):
            mode = event["label"].iloc[0]
            rows.append(("true", mode, np.mean(event[prediction] == mode) > 0.5, event["pred_run"].nunique()))
        for _, event in scored.groupby("pred_run"):
            mode = event[prediction].iloc[0]
            rows.append(("predicted", mode, np.mean(event["label"] == mode) > 0.5, np.nan))
    events = pd.DataFrame(rows, columns=["kind", "mode", "right", "pieces"])

    result = {}
    for mode in LABELS:
        true = events[(events.kind == "true") & (events["mode"] == mode)]
        pred = events[(events.kind == "predicted") & (events["mode"] == mode)]
        recall = true["right"].mean() if len(true) else np.nan
        precision = pred["right"].mean() if len(pred) else np.nan
        result[mode] = {
            "true events": len(true),
            "found": int(true["right"].sum()),
            "predicted events": len(pred),
            "right": int(pred["right"].sum()),
            "event recall": recall,
            "event precision": precision,
            "event F1": 2 * precision * recall / (precision + recall) if precision + recall > 0 else 0.0,
            "pieces per true event": true["pieces"].mean(),
        }
    return pd.DataFrame(result).T
