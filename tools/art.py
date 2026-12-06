# Generates Otto's generic vehicle drawings: Android vector drawables, an HTML preview, and the Kotlin "Art" table.
# usage: python -I art.py <res/drawable dir> <preview.html> <kotlin out>
import sys, math, io

W, H, TW, TH = 1500.0, 600.0, 1500.0, 720.0
CY = TH / 2

def rpoly(pts, closed=True):
    """Path through (x, y, r) points with each corner rounded by r."""
    n = len(pts); out = []
    def toward(a, b, d):
        dx, dy = b[0] - a[0], b[1] - a[1]; l = math.hypot(dx, dy) or 1.0
        d = min(d, l / 2); return (a[0] + dx / l * d, a[1] + dy / l * d)
    for i, p in enumerate(pts):
        r = p[2] if len(p) > 2 else 0
        ends = not closed and (i == 0 or i == n - 1)
        if r <= 0 or ends:
            out.append(("M" if i == 0 else "L") + "%.1f,%.1f" % (p[0], p[1])); continue
        a = toward(p, pts[i - 1], r); b = toward(p, pts[(i + 1) % n], r)
        out.append(("M" if i == 0 else "L") + "%.1f,%.1f" % a + " Q%.1f,%.1f %.1f,%.1f" % (p[0], p[1], b[0], b[1]))
    return " ".join(out) + (" Z" if closed else "")

def circle(cx, cy, r):
    return "M%.1f,%.1f a%.1f,%.1f 0 1,0 %.1f,0 a%.1f,%.1f 0 1,0 %.1f,0 Z" % (cx - r, cy, r, r, 2 * r, r, r, -2 * r)

def rect(x0, y0, x1, y1, r):
    return rpoly([(x0, y0, r), (x1, y0, r), (x1, y1, r), (x0, y1, r)])

def side(v):
    r, cy, sill = v["r"], v["cy"], v["sill"]; R = r + 16
    dx = math.sqrt(R * R - (sill - cy) ** 2)
    top = rpoly(v["profile"], closed=False)
    xf, xr = v["xf"], v["xr"]
    body = top + " L%.1f,%.1f A%.1f,%.1f 0 1,0 %.1f,%.1f L%.1f,%.1f A%.1f,%.1f 0 1,0 %.1f,%.1f Z" % (
        xr + dx, sill, R, R, xr - dx, sill, xf + dx, sill, R, R, xf - dx, sill)
    thick = [body]; thin = []
    fill = [body]
    for x in (xf, xr):
        thick.append(circle(x, cy, r)); fill.append(circle(x, cy, r))
        thin.append(circle(x, cy, r * 0.62)); thin.append(circle(x, cy, r * 0.16))
        for k in range(5):
            a = math.radians(90 + 72 * k)
            thin.append("M%.1f,%.1f L%.1f,%.1f" % (x + r * 0.2 * math.cos(a), cy - r * 0.2 * math.sin(a), x + r * 0.6 * math.cos(a), cy - r * 0.6 * math.sin(a)))
    for w in v["windows"]: thin.append(rpoly([(x, y, 12) for x, y in w]))
    thin += v["lines"]
    for x, y in v["handles"]: thin.append(rect(x, y, x + 52, y + 11, 5))
    hx, hy = v["headlamp"]; tx, ty = v["taillamp"]
    thin.append(v.get("headshape") or rect(hx - 28, hy - 16, hx + 34, hy + 16, 9))
    thin.append(v.get("tailshape") or rect(tx - 22, ty - 24, tx + 14, ty + 24, 8))
    mx, my = v["mirror"]
    thin.append(rpoly([(mx, my, 6), (mx - 34, my - 4, 8), (mx - 38, my - 24, 8), (mx - 6, my - 26, 6)]))
    return thick, thin, fill

def top(v):
    hw = v["hw"]; x0, x1 = v["x0"], v["x1"]; xh, ra, rb, xg = v["xh"], v["roof0"], v["roof1"], v["xg"]
    def both(f): return [f(-1), f(1)]
    body = rpoly([(x0, CY - hw * 0.70, 70), (x0 + 120, CY - hw, 90), (x1 - 70, CY - hw, 50), (x1, CY - hw * 0.84, 40),
                  (x1, CY + hw * 0.84, 40), (x1 - 70, CY + hw, 50), (x0 + 120, CY + hw, 90), (x0, CY + hw * 0.70, 70)])
    thick = [body]; fill = [body]; thin = []
    # windshield, roof, rear glass
    thin.append(rpoly([(xh, CY - hw * 0.82, 26), (ra, CY - hw * 0.68, 14), (ra, CY + hw * 0.68, 14), (xh, CY + hw * 0.82, 26)]))
    thin.append(rect(ra + 14, CY - hw * 0.68, rb - 14, CY + hw * 0.68, 26))
    if xg > rb: thin.append(rpoly([(rb, CY - hw * 0.68, 14), (xg, CY - hw * 0.78, 22), (xg, CY + hw * 0.78, 22), (rb, CY + hw * 0.68, 14)]))
    # side glass, hood creases, mirrors, lamps
    for s in (-1, 1):
        thin.append(rpoly([(xh + 36, CY + s * hw * 0.87, 6), (ra + 6, CY + s * hw * 0.74, 6), (rb - 6, CY + s * hw * 0.74, 6), (max(xg, rb + 30) - 24, CY + s * hw * 0.84, 6), (max(xg, rb + 30) - 30, CY + s * hw * 0.89, 6)]))
        thin.append("M%.1f,%.1f Q%.1f,%.1f %.1f,%.1f" % (x0 + 46, CY + s * hw * 0.52, (x0 + xh) / 2, CY + s * hw * 0.60, xh - 16, CY + s * hw * 0.76))
        m = xh + 26
        e = rpoly([(m, CY + s * hw, 4), (m - 14, CY + s * (hw + 34), 12), (m + 34, CY + s * (hw + 36), 12), (m + 40, CY + s * hw, 4)])
        thick.append(e); fill.append(e)
        thin.append(rpoly([(x0 + 14, CY + s * hw * 0.60, 10), (x0 + 58, CY + s * hw * 0.88, 14), (x0 + 96, CY + s * hw * 0.93, 8), (x0 + 60, CY + s * hw * 0.68, 12)]))
        thin.append(rpoly([(x1 - 8, CY + s * hw * 0.50, 6), (x1 - 8, CY + s * hw * 0.80, 14), (x1 - 46, CY + s * hw * 0.94, 8), (x1 - 34, CY + s * hw * 0.62, 8)]))
        for x in v["doors"]:
            thin.append("M%.1f,%.1f L%.1f,%.1f" % (x, CY + s * hw * 0.985, x, CY + s * hw * 0.80))
    thin.append("M%.1f,%.1f Q%.1f,%.1f %.1f,%.1f" % (x0 + 30, CY - hw * 0.62, x0 + 8, CY, x0 + 30, CY + hw * 0.62))
    thin += v.get("toplines", [])
    return thick, thin, fill

def P(*xy): return list(zip(xy[0::2], xy[1::2]))

V = {}
V["sedan"] = dict(
    r=88, cy=472, sill=500, xf=330, xr=1160,
    profile=[(72, 500), (56, 432, 22), (74, 352, 34), (432, 300, 16), (640, 168, 60), (985, 164, 80), (1225, 288, 26), (1408, 298, 38), (1442, 400, 24), (1426, 500)],
    windows=[P(478, 292, 652, 190, 790, 188, 790, 292), P(812, 292, 812, 188, 965, 186, 1142, 292)],
    lines=["M456,298 L452,470 Q452,494 476,496", "M801,186 L801,496", "M1150,292 C1128,345 1082,360 1064,420 L1058,470", "M140,372 L1400,352", "M1225,288 L1215,300"],
    handles=[(722, 328), (1056, 322)], headlamp=(100, 368), taillamp=(1418, 330), mirror=(474, 292),
    front=(456, 180, 801, 496), rear=(801, 180, 1150, 496), hood=(74, 344, 432, 292), gate=(1225, 280, 1408, 290),
    hw=250, x0=56, x1=1442, xh=432, roof0=640, roof1=985, xg=1225, doors=[456, 801, 1150],
    toplines=["M1238,%.1f L1238,%.1f" % (CY - 195, CY + 195)],
)
V["pickup"] = dict(
    r=100, cy=460, sill=478, xf=300, xr=1185,
    profile=[(52, 478), (40, 404, 16), (54, 298, 28), (402, 280, 14), (542, 138, 40), (902, 134, 34), (922, 292, 10), (1452, 292, 14), (1462, 420, 12), (1450, 478)],
    windows=[P(428, 274, 550, 160, 700, 158, 700, 274), P(722, 274, 722, 158, 884, 156, 890, 274)],
    lines=["M406,282 L404,450 Q404,474 428,474", "M711,150 L711,474", "M906,150 L906,474 L1040,474", "M925,312 L1448,312", "M1402,292 L1402,440", "M110,330 L1456,330"],
    handles=[(642, 304), (838, 304)], headlamp=(78, 322), taillamp=(1444, 330), mirror=(424, 274),
    front=(406, 150, 711, 474), rear=(711, 150, 906, 474), hood=(54, 290, 402, 272), gate=(1456, 292, 1462, 420),
    hw=262, x0=40, x1=1462, xh=402, roof0=542, roof1=902, xg=902, doors=[406, 711, 906],
    toplines=[rect(940, CY - 215, 1428, CY + 215, 14), rect(962, CY - 196, 1408, CY + 196, 10), "M920,%.1f L920,%.1f" % (CY - 240, CY + 240)],
)
V["hatch"] = dict(
    r=85, cy=475, sill=500, xf=340, xr=1132,
    profile=[(102, 500), (88, 432, 22), (110, 346, 32), (442, 300, 16), (642, 164, 56), (1082, 158, 70), (1346, 308, 30), (1396, 400, 24), (1380, 500)],
    windows=[P(488, 292, 656, 188, 800, 186, 800, 292), P(822, 292, 822, 186, 1000, 184, 1006, 292), P(1040, 292, 1034, 186, 1078, 184, 1250, 288)],
    lines=["M466,298 L462,470 Q462,494 486,496", "M811,184 L811,496", "M1020,182 L1022,372", "M170,370 L1380,352", "M1082,158 L1090,172"],
    handles=[(732, 328), (944, 328)], headlamp=(132, 364), taillamp=(1372, 340), mirror=(484, 292),
    front=(466, 178, 811, 496), rear=(811, 178, 1022, 496), hood=(110, 338, 442, 292), gate=(1088, 154, 1350, 302),
    hw=242, x0=88, x1=1396, xh=442, roof0=642, roof1=1082, xg=1340, doors=[466, 811, 1022],
)
V["van"] = dict(
    r=88, cy=472, sill=500, xf=320, xr=1175,
    profile=[(62, 500), (50, 432, 22), (82, 340, 32), (332, 286, 16), (562, 128, 60), (1392, 122, 46), (1442, 300, 26), (1452, 420, 16), (1436, 500)],
    windows=[P(394, 280, 574, 152, 720, 150, 720, 280), P(742, 280, 742, 150, 1010, 150, 1010, 280), P(1032, 280, 1032, 150, 1374, 150, 1404, 280)],
    lines=["M372,290 L370,470 Q370,494 394,496", "M731,144 L731,496", "M1021,144 L1021,470", "M1021,304 L1384,304", "M130,366 L1444,350", "M1392,122 L1400,140"],
    handles=[(662, 318), (752, 318)], headlamp=(104, 358), taillamp=(1436, 330), mirror=(390, 280),
    front=(372, 144, 731, 496), rear=(731, 144, 1021, 496), hood=(82, 332, 332, 278), gate=(1398, 124, 1448, 300),
    hw=258, x0=50, x1=1452, xh=332, roof0=562, roof1=1392, xg=1436, doors=[372, 731, 1021],
)

def vector(w, h, thick, thin, fillmode):
    s = ['<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="%ddp" android:height="%ddp" android:viewportWidth="%d" android:viewportHeight="%d">' % (w / 3, h / 3, w, h)]
    if fillmode:
        for p in thick: s.append('    <path android:fillColor="#FFFFFFFF" android:pathData="%s" />' % p)
    else:
        for p in thick: s.append('    <path android:strokeColor="#FFFFFFFF" android:strokeWidth="5" android:strokeLineJoin="round" android:strokeLineCap="round" android:pathData="%s" />' % p)
        for p in thin: s.append('    <path android:strokeColor="#FFFFFFFF" android:strokeWidth="3" android:strokeLineJoin="round" android:strokeLineCap="round" android:pathData="%s" />' % p)
    s.append('</vector>\n'); return "\n".join(s)

def svg(w, h, thick, thin, fill, marks):
    s = ['<svg viewBox="0 0 %d %d" width="355" style="background:#0A0C10;margin:2px">' % (w, h)]
    for p in fill: s.append('<path d="%s" fill="#5577aa" fill-opacity="0.30"/>' % p)
    for p in thick: s.append('<path d="%s" fill="none" stroke="#A9B4C6" stroke-width="5" stroke-linejoin="round" stroke-linecap="round"/>' % p)
    for p in thin: s.append('<path d="%s" fill="none" stroke="#A9B4C6" stroke-width="3" stroke-linejoin="round" stroke-linecap="round"/>' % p)
    s.append(marks); s.append('</svg>'); return "\n".join(s)

def f(x): return ("%.3f" % x) + "f"

res, preview, kt = sys.argv[1], sys.argv[2], sys.argv[3]
html = ['<body style="background:#222;color:#ccc;font-family:sans-serif">']
code = []
for name, v in V.items():
    a, b, c = side(v)
    io.open("%s/car_%s_lines.xml" % (res, name), "w", newline="\n").write(vector(W, H, a, b, False))
    io.open("%s/car_%s_fill.xml" % (res, name), "w", newline="\n").write(vector(W, H, c, [], True))
    fd, rd, hd, g = v["front"], v["rear"], v["hood"], v["gate"]
    m = '<rect x="%d" y="%d" width="%d" height="%d" fill="none" stroke="orange"/>' % (fd[0], fd[1], fd[2] - fd[0], fd[3] - fd[1])
    m += '<rect x="%d" y="%d" width="%d" height="%d" fill="none" stroke="orange" stroke-dasharray="8"/>' % (rd[0], rd[1], rd[2] - rd[0], rd[3] - rd[1])
    m += '<line x1="%d" y1="%d" x2="%d" y2="%d" stroke="orange" stroke-width="8"/>' % hd + '<line x1="%d" y1="%d" x2="%d" y2="%d" stroke="orange" stroke-width="8"/>' % g
    m += '<circle cx="%d" cy="%d" r="14" fill="yellow"/><circle cx="%d" cy="%d" r="14" fill="red"/>' % (v["headlamp"] + v["taillamp"])
    html.append("<div style=font-size:11px>%s</div>" % name + svg(W, H, a, b, c, "") + svg(W, H, a, b, c, m))
    ta, tb, tc = top(v)
    io.open("%s/car_%s_top_lines.xml" % (res, name), "w", newline="\n").write(vector(TW, TH, ta, tb, False))
    io.open("%s/car_%s_top_fill.xml" % (res, name), "w", newline="\n").write(vector(TW, TH, tc, [], True))
    hw = v["hw"]; d = v["doors"]
    th = (v["x0"] + 30, CY - hw * 0.76, v["xh"] - 8, CY + hw * 0.76)
    m = "".join('<line x1="%d" y1="%d" x2="%d" y2="%d" stroke="orange" stroke-width="6"/>' % (x, CY - hw, x, CY + hw) for x in d)
    m += '<rect x="%d" y="%d" width="%d" height="%d" fill="none" stroke="orange"/>' % (th[0], th[1], th[2] - th[0], th[3] - th[1])
    m += '<line x1="%d" y1="0" x2="%d" y2="720" stroke="red"/><line x1="%d" y1="0" x2="%d" y2="720" stroke="yellow"/>' % (v["x1"], v["x1"], v["x0"] + 18, v["x0"] + 18)
    html.append(svg(TW, TH, ta, tb, tc, "") + svg(TW, TH, ta, tb, tc, m))
    code.append("""private val %s = Art(
    R.drawable.car_%s_lines, R.drawable.car_%s_fill, %df / %df,
    headlamp = Offset(%s, %s), taillamp = Offset(%s, %s),
    frontDoor = floatArrayOf(%s, %s, %s, %s), rearDoor = floatArrayOf(%s, %s, %s, %s),
    hood = Offset(%s, %s) to Offset(%s, %s), tailgate = Offset(%s, %s) to Offset(%s, %s),
    topLines = R.drawable.car_%s_top_lines, topFill = R.drawable.car_%s_top_fill, topRatio = %df / %df,
    topDoors = floatArrayOf(%s, %s, %s), topSides = floatArrayOf(%s, %s),
    topHood = floatArrayOf(%s, %s, %s, %s), topRear = %s, topLampFront = %s, topLampRear = %s,
)
""" % ((name.upper(), name, name, W, H, f(v["headlamp"][0] / W), f(v["headlamp"][1] / H), f(v["taillamp"][0] / W), f(v["taillamp"][1] / H))
       + tuple(f(fd[i] / (W if i % 2 == 0 else H)) for i in range(4)) + tuple(f(rd[i] / (W if i % 2 == 0 else H)) for i in range(4))
       + tuple(f(hd[i] / (W if i % 2 == 0 else H)) for i in range(4)) + tuple(f(g[i] / (W if i % 2 == 0 else H)) for i in range(4))
       + (name, name, TW, TH, f(d[0] / TW), f(d[1] / TW), f(d[2] / TW), f((CY - hw) / TH), f((CY + hw) / TH))
       + (f(th[0] / TW), f(th[1] / TH), f(th[2] / TW), f(th[3] / TH), f(v["x1"] / TW), f((v["x0"] + 18) / TW), f((v["x1"] - 10) / TW))))
io.open(preview, "w", newline="\n").write("\n".join(html))
io.open(kt, "w", newline="\n").write("\n".join(code))
print("ok", len(V))
