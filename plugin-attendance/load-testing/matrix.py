"""Run in a fresh Python process per case. Keep failures and continue other cases."""

import os
import subprocess
import sys

tests = []
for r, order in enumerate([(1, 5, 10, 50), (50, 10, 5, 1), (5, 1, 50, 10)], 1):
    tests.extend(f"{n}_{3 * n}_0_{r}" for n in order)
    tests.extend(f"10_300_{d}_{r}" for d in ([1, 0] if r == 2 else [0, 1]))
    tests.extend((f"mixed_{r}", f"history_{r}"))
tests.extend(("stress_1", "archive_1", "50_150_0_jfr"))


if __name__ == "__main__":
    if os.name == "nt":
        import ctypes

        ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)
    failed = []
    for case in sys.argv[1:] or tests:
        print(case, flush=True)
        for script in ("short", "verify"):
            if subprocess.call([sys.executable, "-X", "utf8", f"load-testing/{script}.py", case]):
                failed.append(case)
                break
    if failed:
        sys.exit(f"Review failures: {failed}")
