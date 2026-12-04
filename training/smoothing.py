"""The same smoothing as the app's ModeSmoother.kt, for the evaluation.

Kept step for step identical to the Kotlin; CheckTree confirms both give the same result on
every frame of every session. See ModeSmoother.kt for why each step exists.
"""
from collections import Counter

MAJORITY_WINDOW_NS = 10_000_000_000
MAX_BRIDGE_NS = 120_000_000_000
MAX_GAP_NS = 10_000_000_000
MIN_DRIVE_NS = 10_000_000_000
HOP_NS = 2_000_000_000


def smooth(starts: list[int], modes: list[str]) -> list[str]:
    """[modes] of frames starting at [starts] (in time order), smoothed."""
    return bridge(starts, majority(starts, modes))


def majority(starts, modes):
    result = []
    for i in range(len(modes)):
        window, j = [], i  # newest first
        while j >= 0 and starts[i] - starts[j] < MAJORITY_WINDOW_NS:
            if j < i and starts[j + 1] - starts[j] > MAX_GAP_NS:
                break
            window.append(modes[j])
            j -= 1
        counts = Counter(window)
        most = max(counts.values())
        result.append(next(m for m in window if counts[m] == most))
    return result


def bridge(starts, modes):
    result = list(modes)

    def hole(i):
        return starts[i + 1] - starts[i] > MAX_GAP_NS

    def drive_length(k, step):
        """How long the unbroken driving run through frame k lasts, walking in direction step."""
        j = k
        while 0 <= j + step < len(modes) and modes[j + step] == "driving" and not hole(min(j, j + step)):
            j += step
        return abs(starts[j] - starts[k]) + HOP_NS

    i = 0
    while i < len(modes):
        if modes[i] != "still":
            i += 1
            continue
        end = i
        while end + 1 < len(modes) and modes[end + 1] == "still" and not hole(end):
            end += 1
        driving_before = i > 0 and modes[i - 1] == "driving" and not hole(i - 1) and drive_length(i - 1, -1) >= MIN_DRIVE_NS
        driving_after = end + 1 < len(modes) and modes[end + 1] == "driving" and not hole(end) and drive_length(end + 1, 1) >= MIN_DRIVE_NS
        if driving_before and driving_after and starts[end] - starts[i] + HOP_NS <= MAX_BRIDGE_NS:
            result[i:end + 1] = ["driving"] * (end + 1 - i)
        i = end + 1
    return result
