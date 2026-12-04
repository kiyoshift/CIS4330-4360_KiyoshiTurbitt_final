"""Trains and evaluates the transport-mode decision trees, then writes them as Kotlin.

    python training/train.py C:/path/to/sessions

The sessions folder is the one copied off the phone, after ExportFrames has written frames.csv
into each session. Writes:
- training/results/: report.md and charts (counts and scores only, no positions)
- predictions.csv into each session folder, for the Kotlin check (CheckTree)
- app/src/main/java/com/kiyoshift/wanderlog/analysis/TransportTree.kt
"""
import os
import sys
from datetime import date

import matplotlib
import numpy as np
import pandas as pd
from sklearn.metrics import confusion_matrix, f1_score, precision_recall_fscore_support
from sklearn.tree import DecisionTreeClassifier

matplotlib.use("Agg")  # draw to files, no window
import matplotlib.pyplot as plt  # noqa: E402

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from frames import LABELS, feature_columns, read_all  # noqa: E402
from kotlin_tree import kotlin_file, predict_like_kotlin  # noqa: E402
from smoothing import smooth  # noqa: E402
from events import event_scores  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
RESULTS = os.path.join(HERE, "results")
KOTLIN = os.path.join(HERE, "..", "app", "src", "main", "java", "com", "kiyoshift", "wanderlog", "analysis", "TransportTree.kt")


def new_tree() -> DecisionTreeClassifier:
    # Depth 5 and at least 20 frames per leaf keep the tree small and stop it memorizing single
    # moments; balanced class weights offset the 3 times larger amount of still data.
    return DecisionTreeClassifier(max_depth=5, min_samples_leaf=20, class_weight="balanced", random_state=0)


def leave_session_out(train: pd.DataFrame, predict: pd.DataFrame, features: list[str]) -> pd.Series:
    """Each session is predicted by a tree trained on all the other sessions. Frames overlap, so
    a random split would put near-copies of test frames into training.
    Trains on the usable labeled frames in [train]; predicts every frame of the held-out
    session in [predict], labeled or not, so the smoothing sees an unbroken sequence."""
    predictions = pd.Series(index=predict.index, dtype=object)
    for session in train["session"].unique():
        others = train["session"] != session
        model = new_tree().fit(train.loc[others, features], train.loc[others, "label"])
        rows = predict["session"] == session
        predictions[rows] = model.predict(predict.loc[rows, features])
    return predictions


def smoothed(frames: pd.DataFrame, column: str) -> pd.Series:
    """[column]'s predictions smoothed within each session (frames in time order)."""
    result = pd.Series(index=frames.index, dtype=object)
    for _, s in frames[frames[column].notna()].groupby("session"):
        s = s.sort_values("timestamp_ns")
        result[s.index] = smooth(s["timestamp_ns"].tolist(), s[column].tolist())
    return result


def scores(truth, predicted) -> dict:
    precision, recall, f1, support = precision_recall_fscore_support(truth, predicted, labels=LABELS, zero_division=0)
    return {
        "per_class": pd.DataFrame({"precision": precision, "recall": recall, "F1": f1, "frames": support}, index=LABELS),
        "macro_f1": f1_score(truth, predicted, labels=LABELS, average="macro"),
        "accuracy": float(np.mean(np.asarray(truth) == np.asarray(predicted))),
        "matrix": confusion_matrix(truth, predicted, labels=LABELS),
    }


def table(df: pd.DataFrame) -> str:
    """A data frame as a Markdown table (numbers to 3 decimals)."""
    def cell(v):
        if isinstance(v, float) and v.is_integer() and abs(v) >= 1:
            return str(int(v))  # a count
        return f"{v:.3f}" if isinstance(v, float) else str(v)
    rows = ["| | " + " | ".join(df.columns) + " |", "|---|" + "---|" * len(df.columns)]
    rows += [f"| {index} | " + " | ".join(cell(v) for v in row) + " |" for index, row in zip(df.index, df.itertuples(index=False))]
    return "\n".join(rows)


def matrix_markdown(matrix) -> str:
    rows = ["| true \\ predicted | " + " | ".join(LABELS) + " |", "|---|" + "---|" * len(LABELS)]
    rows += [f"| {label} | " + " | ".join(str(v) for v in matrix[i]) + " |" for i, label in enumerate(LABELS)]
    return "\n".join(rows)


def plot_matrix(matrix, title: str, path: str):
    shares = matrix / matrix.sum(axis=1, keepdims=True)
    fig, ax = plt.subplots(figsize=(4.2, 3.6))
    ax.imshow(shares, cmap="Blues", vmin=0, vmax=1)
    for i in range(len(LABELS)):
        for j in range(len(LABELS)):
            ax.text(j, i, f"{shares[i, j]:.0%}\n({matrix[i, j]})", ha="center", va="center",
                    color="white" if shares[i, j] > 0.6 else "black", fontsize=9)
    ax.set_xticks(range(len(LABELS)), LABELS)
    ax.set_yticks(range(len(LABELS)), LABELS)
    ax.set_xlabel("predicted")
    ax.set_ylabel("true")
    ax.set_title(title, fontsize=10)
    fig.tight_layout()
    fig.savefig(path, dpi=150)
    plt.close(fig)


def plot_sessions(per_session: pd.DataFrame, path: str):
    fig, ax = plt.subplots(figsize=(8, 3.6))
    x = np.arange(len(per_session))
    ax.bar(x - 0.2, per_session["accel_only"], 0.4, label="accel only")
    ax.bar(x + 0.2, per_session["with_gyro"], 0.4, label="accel + gyro")
    ax.set_xticks(x, [f"{s[4:6]}/{s[6:8]} {s[9:11]}:{s[11:13]}\n{m}" for s, m in zip(per_session.index, per_session["modes"])],
                  fontsize=7, rotation=60, ha="right")
    ax.set_ylim(0, 1)
    ax.set_ylabel("share of frames right")
    ax.set_title("Each session predicted by a tree trained on the others", fontsize=10)
    ax.legend(fontsize=8)
    fig.tight_layout()
    fig.savefig(path, dpi=150)
    plt.close(fig)


def main(sessions_root: str):
    os.makedirs(RESULTS, exist_ok=True)
    frames = read_all(sessions_root)
    labeled_all = frames[frames["label"].notna()]
    # Frames whose 25-50 Hz band was not measured (older recordings near 50 Hz) are left out:
    # in those recordings a blank band lined up with driving, a shortcut the tree would learn.
    used = frames["label"].notna() & frames["acc_band_25_50"].notna()
    labeled = frames[used].copy()
    acc_features = feature_columns(frames, with_gyro=False)
    all_features = feature_columns(frames, with_gyro=True)
    # The accel + gyro model only sees frames that have gyroscope data (see MotionFrames).
    has_gyro = frames["gyr_mean"].notna()
    gyro_rows = labeled[labeled["gyr_mean"].notna()]

    frames["accel_only"] = leave_session_out(labeled, frames, acc_features)
    frames["with_gyro"] = leave_session_out(gyro_rows, frames[has_gyro], all_features)
    frames["accel_smoothed"] = smoothed(frames, "accel_only")
    scored = frames[used]
    scored_gyro = scored[scored["gyr_mean"].notna()]

    accel_all = scores(scored["label"], scored["accel_only"])
    accel_same = scores(scored_gyro["label"], scored_gyro["accel_only"])
    gyro = scores(scored_gyro["label"], scored_gyro["with_gyro"])
    accel_smooth = scores(scored["label"], scored["accel_smoothed"])
    events_raw = event_scores(frames.loc[frames["accel_only"].notna()].assign(label=frames["label"].where(used)), "accel_only")
    events_smooth = event_scores(frames.loc[frames["accel_smoothed"].notna()].assign(label=frames["label"].where(used)), "accel_smoothed")

    per_session = scored.groupby("session").apply(lambda s: pd.Series({
        "frames": len(s),
        "modes": "+".join(m[0].upper() for m in LABELS if (s["label"] == m).any()),
        "accel_only": np.mean(s["label"] == s["accel_only"]),
        "with_gyro": np.mean(s["label"] == s["with_gyro"]) if s["with_gyro"].notna().any() else np.nan,
        "accel_smoothed": np.mean(s["label"] == s["accel_smoothed"]),
    }), include_groups=False)

    # Final trees on every labeled frame: the ones the app runs.
    final_acc = new_tree().fit(labeled[acc_features], labeled["label"])
    final_gyro = new_tree().fit(gyro_rows[all_features], gyro_rows["label"])

    # The Kotlin code must agree with sklearn on every frame, including missing values.
    for model, features, rows in [(final_acc, acc_features, frames), (final_gyro, all_features, frames[frames["gyr_mean"].notna()])]:
        x = rows[features].to_numpy()
        if list(model.predict(rows[features])) != predict_like_kotlin(model, x):
            raise SystemExit("The Kotlin rule disagrees with sklearn: do not ship this tree")

    write_predictions(sessions_root, frames, final_acc, acc_features, final_gyro, all_features)
    summary = (f"Trained {date.today()} on {len(labeled)} labeled frames ({len(gyro_rows)} with gyroscope) "
               f"from {labeled['session'].nunique()} sessions.")
    with open(KOTLIN, "w", encoding="utf-8", newline="\n") as out:
        out.write(kotlin_file([
            ("accelOnly", "Mode from accelerometer features (acc_*) only.", final_acc, acc_features),
            ("withGyro", "Mode from accelerometer and gyroscope features; needs gyr_* values.", final_gyro, all_features),
        ], summary))

    plot_matrix(accel_all["matrix"], "Accel only", os.path.join(RESULTS, "confusion_accel_only.png"))
    plot_matrix(gyro["matrix"], "Accel + gyro", os.path.join(RESULTS, "confusion_with_gyro.png"))
    plot_matrix(accel_smooth["matrix"], "Accel only, smoothed", os.path.join(RESULTS, "confusion_accel_smoothed.png"))
    plot_sessions(per_session, os.path.join(RESULTS, "per_session.png"))
    write_report(labeled, labeled_all, frames, accel_all, accel_same, gyro, accel_smooth, events_raw, events_smooth,
                 per_session, final_acc, acc_features, final_gyro, all_features)
    print(open(os.path.join(RESULTS, "report.md"), encoding="utf-8").read())


def write_predictions(root, frames, final_acc, acc_features, final_gyro, all_features):
    """predictions.csv per session: what the final trees say for every frame (labeled or not),
    and the accel-only modes after smoothing."""
    for session, rows in frames.groupby("session"):
        rows = rows.sort_values("timestamp_ns")
        out = pd.DataFrame({"timestamp_ns": rows["timestamp_ns"], "accel_only": final_acc.predict(rows[acc_features])})
        out["accel_smoothed"] = smooth(out["timestamp_ns"].tolist(), out["accel_only"].tolist())
        gyro = rows["gyr_mean"].notna()
        out["with_gyro"] = ""
        if gyro.any():
            out.loc[gyro, "with_gyro"] = final_gyro.predict(rows.loc[gyro, all_features])
        out.to_csv(os.path.join(root, session, "predictions.csv"), index=False)


def importances(model, features, top=8) -> str:
    pairs = sorted(zip(model.feature_importances_, features), reverse=True)[:top]
    return "\n".join(f"- `{name}`: {share:.0%}" for share, name in pairs if share > 0)


def write_report(labeled, labeled_all, frames, accel_all, accel_same, gyro, accel_smooth, events_raw, events_smooth, per_session, final_acc, acc_features, final_gyro, all_features):
    counts = labeled.groupby("label").size().reindex(LABELS)
    before = labeled_all.groupby("label").size().reindex(LABELS)
    kept = "\n".join(
        f"| {m} | {before[m]} | {before[m] - counts[m]} ({(before[m] - counts[m]) / before[m]:.0%}) | {counts[m]} | {counts[m] * 2 / 60:.0f} |"
        for m in LABELS
    )
    text = f"""# Transport-mode classifier: results

Generated by `training/train.py` on {date.today()}.
Leave-session-out: each session is predicted by a tree trained on all the others; the
predictions of all sessions are pooled into one confusion matrix.

## Data

{len(frames)} frames from {frames['session'].nunique()} sessions; {len(labeled_all)} labeled after leaving out
10 s around every switch, Start and Stop. Frames whose 25-50 Hz band was not measured
(older recordings near 50 Hz) are left out too, so that "blank" cannot stand in for a mode.
Used: {len(labeled)} frames from {labeled['session'].nunique()} sessions. Classes are weighted equally in training.

| mode | labeled | left out (band blank) | used | minutes used |
|---|---|---|---|---|
{kept}

Known hard case: some still stretches were spent in a parked car with the engine running.
They carry the same 25-50 Hz engine vibration as a car waiting at a red light, and stay
labeled still, as defined.

## Scores

| model | frames | accuracy | macro F1 |
|---|---|---|---|
| accel only | {len(labeled)} | {accel_all['accuracy']:.3f} | {accel_all['macro_f1']:.3f} |
| accel only, frames with gyro | {int(accel_same['matrix'].sum())} | {accel_same['accuracy']:.3f} | {accel_same['macro_f1']:.3f} |
| accel + gyro | {int(gyro['matrix'].sum())} | {gyro['accuracy']:.3f} | {gyro['macro_f1']:.3f} |

### Accel only

{accel_all['per_class'].pipe(table)}

{matrix_markdown(accel_all['matrix'])}

### Accel + gyro

{gyro['per_class'].pipe(table)}

{matrix_markdown(gyro['matrix'])}

## Smoothing (accel only)

Majority of the last 5 frames, then still stretches of up to 2 min between two drives become
driving (see `ModeSmoother.kt`). Each held-out session's frames are all predicted and
smoothed in order; only the usable labeled frames are scored.

| | accuracy | macro F1 | still F1 | walking F1 | driving F1 |
|---|---|---|---|---|---|
| per frame, before | {accel_all['accuracy']:.3f} | {accel_all['macro_f1']:.3f} | {' | '.join(f"{v:.3f}" for v in accel_all['per_class']['F1'])} |
| per frame, smoothed | {accel_smooth['accuracy']:.3f} | {accel_smooth['macro_f1']:.3f} | {' | '.join(f"{v:.3f}" for v in accel_smooth['per_class']['F1'])} |

{matrix_markdown(accel_smooth['matrix'])}

### Events

An event is a run of one mode with no hole over 10 s. A true event is found when most of its
frames got its mode; a predicted event is right when most of its scored frames had its mode.
"Pieces" is how many predicted events a true event is broken into (1 is ideal).

Before smoothing:

{events_raw.pipe(table)}

Smoothed:

{events_smooth.pipe(table)}

## Per session

{per_session.pipe(table)}

## What the final trees use most (share of the tree's total impurity decrease)

Accel only:
{importances(final_acc, acc_features)}

Accel + gyro:
{importances(final_gyro, all_features)}
"""
    with open(os.path.join(RESULTS, "report.md"), "w", encoding="utf-8") as out:
        out.write(text)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
