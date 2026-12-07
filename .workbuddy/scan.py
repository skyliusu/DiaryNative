import sys

W, H = 1200, 2670
data = sys.stdin.buffer.read()
print("bytes", len(data), "expected", W * H * 3)
if len(data) < W * H * 3:
    sys.exit(1)


def px(x, y):
    i = (y * W + x) * 3
    return data[i], data[i + 1], data[i + 2]


def row_is_orange(y):
    c = 0
    for x in range(0, W, 8):
        r, g, b = px(x, y)
        if r > 200 and 50 < g < 150 and b < 80:
            c += 1
    return c


rows = [y for y in range(H - 1, 0, -1) if row_is_orange(y) > (W // 8) // 2]
print("orange rows", len(rows))
if rows:
    print("orange min y", min(rows), "max y", max(rows))


def is_white(y):
    r, g, b = px(W // 2, y)
    return r > 240 and g > 240 and b > 240


whites = [y for y in range(H - 1, 0, -1) if is_white(y)]
print("white rows", len(whites))
if whites:
    print("white min y", min(whites), "max y", max(whites))
for y in [H - 1, H - 5, H - 20, H - 60, H - 100, H - 150, H - 200]:
    print("y", y, "center", px(W // 2, y), "x300", px(300, y))
