import sys

W, H = 1200, 2670
data = sys.stdin.buffer.read()


def px(x, y):
    i = (y * W + x) * 3
    return data[i], data[i + 1], data[i + 2]


def classify(y, x=200):
    r, g, b = px(x, y)
    if r > 250 and g > 250 and b > 250:
        return "white"
    if r > 245 and 230 < g < 245 and 215 < b < 235:
        return "peach"
    if 235 < r < 250 and 235 < g < 250 and 235 < b < 250:
        return "gray"
    if r > 200 and 50 < g < 150 and b < 80:
        return "orange"
    return f"({r},{g},{b})"


# print compressed runs at x=200 and x=600
for x in (200, 600):
    print("=== x =", x, "===")
    runs = []
    cur = None
    start = None
    for y in range(1500, H):
        c = classify(y, x)
        if c != cur:
            if cur is not None:
                runs.append((start, y - 1, cur))
            cur = c
            start = y
    runs.append((start, H - 1, cur))
    for a, b, c in runs:
        if b - a >= 3:
            print(f"{a}..{b} ({b - a + 1}px) {c}")
