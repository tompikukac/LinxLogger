#!/usr/bin/env python3
"""
M20d: generates the LinxLogger watch face (Watch Face Format v1) — src/main/res/raw/watchface.xml.
Edit this file, not the XML. Layout = design H from the sketches (2026-12-17; docs/milestones.md, M20d): big clock,
"date · shoe steps" under it, the 3-hour graph across the lower half with the glucose value + arrow + age over its top
on a see-through background, the whole left rim = the 15-min change as the phone's change bar (green→red gradient,
stretched middle, ticks, white zero line, notch + pointer), on the right the 24 h average and the battery arcs.
Images (pointer, shoe) are drawn by this script with headless Chrome into res/drawable-nodpi/.

Glucose numbers come from the LinxLogger watch app's complications (each slot defaults to its LinxLogger
source and stays customisable); time, date, steps and battery come from the watch itself. All coordinates are
in a 450 × 450 face. Colours = the phone's (ui/theme/Color.kt, wear/WatchData.kt Gauge, Sparkline.colourOf).

Check: xmllint --noout --schema <wff-xsd>/1/watchface.xsd src/main/res/raw/watchface.xml
"""
import math
import os

PKG = "com.example.linxlogger"            # the watch app (real flavour) — default data sources
SRC = f"{PKG}/{PKG}.wear."

TEXT = "#FFF1E2E6"
MUTED = "#FF9A929C"
CAPTION = "#FF8F8790"
TRACK = "#FF2A2529"
NO_DATA = MUTED
BLUE, TURQ, GREEN, YELLOW, RED, ALARM = "#FF9EB8E8", "#FF94D3CC", "#FF7DBF7A", "#FFE8D58C", "#FFE89A9A", "#FFFF4D55"
ORANGE, VERY_FAST, GREY = "#FFFF8A5C", "#FFF0646C", "#FF5A5560"
MAUVE = "#FFD7B4C4"

C = 225          # face centre
R = 211          # rim arc radius
ARC_W = 10       # rim arc thickness
CH_POS, AV_POS, BA_POS = (76, 222), (372, 138), (396, 218)   # centre of each rim number (caption under it)
VAL = "[COMPLICATION.RANGED_VALUE_VALUE]"
def no_data(gmin):
    """"No data" test (the watch app sends "--" at the gauge minimum). Written as `<` with the gauge's fixed
    minimum: the Samsung runtime drew nothing at all for the items whose first test was `VAL <= MIN` (2026-12-17)."""
    return f"{VAL} < {gmin + 0.01}"


def fraction(gmin, gmax):
    return f"(({VAL} - {gmin}) / {gmax - gmin})"
AMBIENT_HIDE = '<Variant mode="AMBIENT" target="alpha" value="0"/>'
NOTHING = '<Group name="none" x="0" y="0" width="1" height="1"/>'   # a Condition branch that draws nothing


def font(size, color, weight="NORMAL"):
    return f'<Font family="SYNC_TO_DEVICE" size="{size}" weight="{weight}" color="{color}">'


def text(x, y, w, h, size, color, template, params, align="CENTER", weight="NORMAL", ambient_hide=False):
    p = "".join(f'<Parameter expression="{e}"/>' for e in params)
    body = f"<Template>{template}{p}</Template>" if params else template   # fixed text goes straight into Font
    variant = AMBIENT_HIDE if ambient_hide else ""
    return (f'<PartText x="{x:.0f}" y="{y:.0f}" width="{w:.0f}" height="{h:.0f}">{variant}'
            f'<Text align="{align}">{font(size, color, weight)}{body}</Font></Text></PartText>')


def arc(start, end, color, start_expr=None, end_expr=None):
    t = ""
    if start_expr:
        t += f'<Transform target="startAngle" value="{start_expr}"/>'
    if end_expr:
        t += f'<Transform target="endAngle" value="{end_expr}"/>'
    return (f'<PartDraw x="0" y="0" width="450" height="450">'
            f'<Arc centerX="{C}" centerY="{C}" width="{2 * R}" height="{2 * R}" startAngle="{start}" endAngle="{end}" direction="CLOCKWISE">'
            f'<Stroke color="{color}" thickness="{ARC_W}" cap="ROUND"/>{t}</Arc></PartDraw>')


def indicator(expr):
    """1 when expr is true, else 0, as a number — for "X < n" and "1 == 1" (the only tests the face uses)."""
    if expr.replace(" ", "") == "1==1":
        return "1"
    lhs, rhs = expr.split(" < ")
    return f"clamp(({rhs} - ({lhs})) * 100000, 0, 1)"


def condition(cases, default=""):
    """cases = [(expression, xml)] — the first true one shows; default otherwise.
    No <Condition>: every case is drawn all the time and the wrong ones are made fully transparent by an alpha
    expression. The Galaxy runtime (2026-12-17) stopped drawing a slot's <Condition> for good once the data moved
    it to another branch (no data → value, green → yellow) — blank until the face was reinstalled."""
    if default:
        cases = cases + [("1 == 1", default)]
    out, none_before = [], "1"
    for e, x in cases:
        if not x:
            none_before = f"{none_before} * (1 - {indicator(e)})"
            continue
        shown = f"255 * {indicator(e)} * {none_before}" if none_before != "1" else f"255 * {indicator(e)}"
        out.append(f'<Group name="case" x="0" y="0" width="450" height="450" alpha="0">'
                   f'<Transform target="alpha" value="{shown}"/>{x}</Group>')
        none_before = f"{none_before} * (1 - {indicator(e)})"
    return "".join(out)


def arc_label(pos, color, template, params, caption, size=23):
    x, y = pos
    return (text(x - 42, y - 22, 84, 27, size, color, template, params, weight="BOLD")
            + text(x - 42, y + 3, 84, 18, 13, CAPTION, caption, []))


def slot(slot_id, name, provider, types, body_by_type, box, ambient_hide=True):
    """A full-face slot (children in face coordinates); box = the tap/highlight area — the Samsung runtime also
    clips the slot's drawing to it, so it must cover everything the slot draws."""
    bx, by, bw, bh = box
    first = types.split()[0]
    comps = "".join(f'<Complication type="{t}">{b}</Complication>' for t, b in body_by_type.items())
    variant = AMBIENT_HIDE if ambient_hide else ""
    return (f'<ComplicationSlot slotId="{slot_id}" displayName="{name}" x="0" y="0" width="450" height="450" '
            f'supportedTypes="{types} EMPTY" isCustomizable="TRUE">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="EMPTY" '
            f'primaryProvider="{SRC}{provider}" primaryProviderType="{first}"/>'
            f'<BoundingBox x="{bx:.0f}" y="{by:.0f}" width="{bw:.0f}" height="{bh:.0f}"/>'
            f'{comps}{variant}</ComplicationSlot>')


def gauge_box(lo, hi, label_pos, r_in=R - ARC_W, r_out=R + ARC_W):
    """Tap area of a rim gauge = everything it draws (the watch clips a slot's drawing to this box):
    the arc incl. its stroke and round caps (r_in…r_out), plus the number and caption under it."""
    pts = [pt(r, a) for a in range(lo, hi + 1) for r in (r_in, r_out)]
    lx, ly = label_pos
    pts += [(lx - 42, ly - 22), (lx + 42, ly + 21)]
    x0 = max(0, min(p[0] for p in pts)); y0 = max(0, min(p[1] for p in pts))
    x1 = min(450, max(p[0] for p in pts)); y1 = min(450, max(p[1] for p in pts))
    return x0, y0, x1 - x0, y1 - y0


def pt(r, angle):
    a = math.radians(angle)
    return C + r * math.sin(a), C - r * math.cos(a)


# ---- rim gauges --------------------------------------------------------------------------------------------
# Angles: 0 = 12 o'clock, clockwise. Left side fills upwards from its lower end, right side upwards from its lower end too.

def gauge_fill_up_left(lo, hi, colours, gmin, gmax):
    """Left arc lo < hi (e.g. −100…−64): fill from lo; colours = [(expression, colour)]; gmin/gmax = gauge range."""
    end = f"{lo} + {hi - lo} * {fraction(gmin, gmax)}"
    cases = [(e, arc(lo, hi, c, end_expr=end)) for e, c in colours]
    return condition([(no_data(gmin), NOTHING)] + cases)


def gauge_fill_up_right(lo, hi, colours, gmin, gmax):
    """Right arc lo < hi (e.g. 22…58): fill from hi (the lower end) upwards."""
    start = f"{hi} - {hi - lo} * {fraction(gmin, gmax)}"
    cases = [(e, arc(lo, hi, c, start_expr=start)) for e, c in colours]
    return condition([(no_data(gmin), NOTHING)] + cases)


def coloured_text(pos, colours, caption, no_data_when, size=23):
    cases = [(no_data_when, arc_label(pos, NO_DATA, "%s", ["[COMPLICATION.TEXT]"], caption, size))]
    cases += [(e, arc_label(pos, c, "%s", ["[COMPLICATION.TEXT]"], caption, size)) for e, c in colours]
    return condition(cases)


def empty_gauge(pos, lo, hi, caption):
    return arc(lo, hi, TRACK) + arc_label(pos, NO_DATA, "--", [], caption)


# 15-min change = the phone's change bar (design E, stats/ChangeBarScale.kt) bent onto the whole left rim:
# +3 at the top (−22°), 0 in the middle (−61°), −2 at the bottom (−100°); the middle is stretched — each half split
# by the DeltaBand limits: steady 40 %, changing 25 %, fast 20 %, very fast 15 %. Keep in step with ChangeBarScale.
CH_TOP, CH_BOT = -22, -100
CH_W = 14
UP = [(0, 0), (0.5, .40), (1.5, .65), (2.5, .85), (3, 1)]      # mmol/L → share of the upper half
DOWN = [(0, 0), (0.5, .40), (1.0, .65), (1.5, .85), (2.0, 1)]  # −mmol/L → share of the lower half
TICKS = [2.5, 1.5, 0.5, -0.5, -1.0, -1.5]
BAR_GRADIENT = [(3.0, VERY_FAST), (2.4, VERY_FAST), (0.35, GREEN), (-0.35, GREEN), (-1.7, VERY_FAST), (-2.0, VERY_FAST)]
CH_NO_DATA = -2.99    # the watch app sends "--" at −3 (the gauge minimum); real changes are clamped to ≥ −2.9


def piece(knots, v):
    for (a, fa), (b, fb) in zip(knots, knots[1:]):
        if v <= b:
            return fa + (v - a) / (b - a) * (fb - fa)
    return 1.0


def ch_frac(d):
    """0 = top of the bar, 0.5 = zero, 1 = bottom (= ChangeBarScale.frac)."""
    return 0.5 - 0.5 * piece(UP, d) if d >= 0 else 0.5 + 0.5 * piece(DOWN, -d)


def ch_angle(f):
    return CH_TOP + (CH_BOT - CH_TOP) * f


def rgb(c):
    return [int(c[i:i + 2], 16) for i in (3, 5, 7)]


def bar_colour(f):
    stops = [(ch_frac(v), rgb(c)) for v, c in BAR_GRADIENT]
    for (fa, ca), (fb, cb) in zip(stops, stops[1:]):
        if f <= fb:
            t = 0 if fb == fa else (f - fa) / (fb - fa)
            return "#FF" + "".join("%02X" % round(x + (y - x) * t) for x, y in zip(ca, cb))
    return "#FF" + "".join("%02X" % x for x in stops[-1][1])


def change_bar():
    """The gradient as 2° arc pieces (a gradient stroke on an arc isn't reliable on the Galaxy runtime), round ends,
    dark band ticks on the inner edge, a white zero line."""
    out, n = [], 39
    for i in range(n):
        f0, f1 = i / n, (i + 1) / n
        lo, hi = ch_angle(f1), ch_angle(f0)            # angles grow clockwise: the bottom end is the lower angle
        out.append(f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="{C}" centerY="{C}" width="{2 * R}" '
                   f'height="{2 * R}" startAngle="{lo - 0.3:.2f}" endAngle="{hi:.2f}" direction="CLOCKWISE">'
                   f'<Stroke color="{bar_colour((f0 + f1) / 2)}" thickness="{CH_W}" cap="BUTT"/></Arc></PartDraw>')
    for f in (0, 1):
        x, y = pt(R, ch_angle(f))
        out.append(f'<PartDraw x="0" y="0" width="450" height="450"><Ellipse x="{x - CH_W / 2:.1f}" y="{y - CH_W / 2:.1f}" '
                   f'width="{CH_W}" height="{CH_W}"><Fill color="{bar_colour(f)}"/></Ellipse></PartDraw>')

    def radial(f, r0, r1, colour, w):
        (x0, y0), (x1, y1) = pt(r0, ch_angle(f)), pt(r1, ch_angle(f))
        return (f'<PartDraw x="0" y="0" width="450" height="450"><Line startX="{x0:.1f}" startY="{y0:.1f}" '
                f'endX="{x1:.1f}" endY="{y1:.1f}"><Stroke color="{colour}" thickness="{w}"/></Line></PartDraw>')
    out += [radial(ch_frac(t), R - CH_W / 2, R - CH_W / 2 + 4, "#8C1E1A1C", 1.2) for t in TICKS]
    out.append(radial(0.5, R - CH_W / 2, R + CH_W / 2, "#FFFFFFFF", 1.6))
    return "".join(out)


def ch_angle_expr():
    """Pointer angle for the current change: the same piecewise-linear scale as an expression per piece."""
    cases = [(f"{VAL} < {CH_NO_DATA}", NOTHING), (f"{VAL} < -2", pointer(f"{ch_angle(1):.2f}"))]
    for knots, sign in ((DOWN, -1), (UP, 1)):
        for (a, fa), (b, fb) in zip(knots, knots[1:]):
            # change d in a…b (d = sign·VAL): share = fa + (d − a)/(b − a)·(fb − fa); angle = mid ∓ half·share
            mid, half = ch_angle(0.5), (CH_TOP - CH_BOT) / 2   # −61°, 39°
            d = VAL if sign > 0 else f"(0 - {VAL})"
            share = f"({fa} + ({d} - {a}) * {(fb - fa) / (b - a):.4f})"
            angle = f"{mid} + {half} * {share}" if sign > 0 else f"{mid} - {half} * {share}"
            if sign < 0:
                cond = f"{VAL} < {-a}"                  # −b ≤ VAL < −a (the lower pieces were checked first)
            else:
                cond = f"{VAL} < {b}" if b < 3 else "1 == 1"
            cases.append((cond, pointer(angle)))
    # order: −2…−1.5, −1.5…−1, −1…−0.5, −0.5…0, then 0…0.5 … 2.5…3 — "<" tests in rising order
    down = cases[2:6][::-1]
    return condition(cases[:2] + down + cases[6:])


def pointer(angle_expr):
    """Notch across the bar + light pointer from the inside, drawn at 12 o'clock (pointer.png) and rotated."""
    return (f'<PartImage x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
            f'<Transform target="angle" value="{angle_expr}"/><Image resource="pointer"/></PartImage>')


change = slot(2, "15-min change", "ChangeComplication", "RANGED_VALUE", {
    "RANGED_VALUE": change_bar() + ch_angle_expr()
                    + condition([(f"{VAL} < {CH_NO_DATA}", arc_label(CH_POS, NO_DATA, "--", [], "15 min", 25))],
                                arc_label(CH_POS, TEXT, "%s", ["[COMPLICATION.TEXT]"], "15 min", 25)),
    "EMPTY": change_bar() + arc_label(CH_POS, NO_DATA, "--", [], "15 min", 25),
}, gauge_box(CH_BOT, CH_TOP, CH_POS, r_in=R - CH_W / 2 - 16, r_out=R + CH_W / 2 + 2))

# 24 h average, right upper, 3–10 mmol/L (the phone's averages bar colours)
AV_LO, AV_HI, AV_MID = 22, 58, 40
AV_COLOURS = [(f"{VAL} < 5", GREY), (f"{VAL} < 6", GREEN), (f"{VAL} < 9", YELLOW), ("1 == 1", GREY)]
AV_TEXT = [(f"{VAL} < 5", MUTED), (f"{VAL} < 6", GREEN), (f"{VAL} < 9", YELLOW), ("1 == 1", MUTED)]
average = slot(3, "Average 24 h", "AverageComplication", "RANGED_VALUE", {
    "RANGED_VALUE": arc(AV_LO, AV_HI, TRACK) + gauge_fill_up_right(AV_LO, AV_HI, AV_COLOURS, 3, 10)
                    + coloured_text(AV_POS, AV_TEXT, "Ø 24 h", no_data(3)),
    "EMPTY": empty_gauge(AV_POS, AV_LO, AV_HI, "Ø 24 h"),
}, gauge_box(AV_LO, AV_HI, AV_POS))

# watch battery, right lower — the watch's own data, not a slot
BA_LO, BA_HI = 64, 100
battery = (
    f'<Group name="battery" x="0" y="0" width="450" height="450">{AMBIENT_HIDE}'
    + arc(BA_LO, BA_HI, TRACK)
    + arc(BA_LO, BA_HI, MAUVE, start_expr=f"{BA_HI} - {(BA_HI - BA_LO) / 100} * [BATTERY_PERCENT]")
    + arc_label(BA_POS, MAUVE, "%s%%", ["[BATTERY_PERCENT]"], "battery")
    + "</Group>"
)

# ---- glucose value, age, graph --------------------------------------------------------------------------------
PILL = (92, 248, 266, 76)          # see-through background of the value row, over the top of the graph
PILL_COLOUR = "#66000000"          # black at 40 % (user 2026-12-17: "a lot more transparent" than the sketch's 85 %)
VALUE_BOX = (92, 250, 206, 72)     # value + arrow, right-aligned; the age starts right of it
pill = (f'<PartDraw x="{PILL[0]}" y="{PILL[1]}" width="{PILL[2]}" height="{PILL[3]}">{AMBIENT_HIDE}'
        f'<RoundRectangle x="0" y="0" width="{PILL[2]}" height="{PILL[3]}" cornerRadiusX="22" cornerRadiusY="22">'
        f'<Fill color="{PILL_COLOUR}"/></RoundRectangle></PartDraw>')
GLUCOSE_COLOURS = [  # the chart line colours on the displayed value (ChartMath thresholds)
    (no_data(2), NO_DATA), (f"{VAL} < 2.95", BLUE), (f"{VAL} < 3.85", TURQ), (f"{VAL} < 7.85", GREEN),
    (f"{VAL} < 10.05", YELLOW), (f"{VAL} < 13.05", RED), ("1 == 1", ALARM),
]


def value_text(color):
    x, y, w, h = VALUE_BOX
    return text(x, y, w, h, 66, color, "%s", ["[COMPLICATION.TEXT]"], align="END", weight="BOLD")


value = slot(4, "Glucose", "GlucoseGaugeComplication", "RANGED_VALUE SHORT_TEXT", {
    "RANGED_VALUE": condition([(e, value_text(c)) for e, c in GLUCOSE_COLOURS]),
    "SHORT_TEXT": value_text(TEXT),
    "EMPTY": text(*VALUE_BOX, 66, NO_DATA, "--", [], align="END", weight="BOLD"),
}, VALUE_BOX, ambient_hide=False)

age = slot(5, "Reading age", "AgeComplication", "SHORT_TEXT", {
    "SHORT_TEXT": text(304, 282, 60, 30, 20, MUTED, "%s", ["[COMPLICATION.TEXT]"], align="START"),
}, (302, 276, 64, 40))

# Old or missing value (sketches S1–S6, 2026-12-17): the watch app's StatusComplication draws a transparent picture
# over the value area — a veil over the value (and the change number once old), the "32m old" / "SENSOR ENDED" tag,
# the reason line, "Warming up" in place of the value. A picture with no Conditions: the Galaxy runtime stopped drawing
# slots that left their "no data" branch (2026-12-17). Box = StatusComplication.TOP / HEIGHT (wear app).
STATUS = (0, 0, 450, 380)       # from the top: ≥ 15 min old it also veils the change arc (y ≈ 15…275)
status = slot(7, "Glucose status", "StatusComplication", "SMALL_IMAGE", {
    "SMALL_IMAGE": f'<PartImage x="{STATUS[0]}" y="{STATUS[1]}" width="{STATUS[2]}" height="{STATUS[3]}">'
                   f'<Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>',
}, STATUS)

GRAPH = (0, 278, 450, 164)   # = GraphComplication's WIDTH/HEIGHT and SLOT_TOP (wear app) — change both together
# SMALL_IMAGE (photo kind), not PHOTO_IMAGE: the Galaxy Watch refuses PHOTO_IMAGE as a default data type.
graph = slot(6, "3-hour graph", "GraphComplication", "SMALL_IMAGE", {
    "SMALL_IMAGE": f'<PartImage x="{GRAPH[0]}" y="{GRAPH[1]}" width="{GRAPH[2]}" height="{GRAPH[3]}">'
                   f'<Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>',
}, GRAPH)   # the whole graph area: the watch clips a slot to its box

# ---- clock and date --------------------------------------------------------------------------------------------
# lowered from the top edge (clear of the rim arcs and the watch's status icons)
clock = (f'<DigitalClock x="0" y="64" width="450" height="100">'
         f'<TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="0" y="0" width="450" height="100">'
         f'{font(86, TEXT, "MEDIUM")}</Font></TimeText></DigitalClock>')
# "SAT 12 ·" | shoe | "1,183" — the date bigger and brighter, the steps twice as big with a shoe instead of "steps"
DATE = "#FFE8DCE1"
date_line = (text(0, 166, 186, 36, 27, DATE, "%s %s  ·", ["[DAY_OF_WEEK_S]", "[DAY]"], align="END",
                  weight="SEMI_BOLD", ambient_hide=True)
             + f'<PartImage x="196" y="167" width="34" height="34">{AMBIENT_HIDE}<Image resource="shoe"/></PartImage>'
             + text(238, 158, 212, 50, 40, TEXT, "%s", ["[STEP_COUNT]"], align="START", weight="BOLD",
                    ambient_hide=True))

face = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by watchface/make_watchface.py — edit that, not this file. -->
<WatchFace width="450" height="450" clipShape="CIRCLE">
<Metadata key="CLOCK_TYPE" value="DIGITAL"/>
<Metadata key="PREVIEW_TIME" value="10:08:32"/>
<Scene backgroundColor="#FF000000">
{graph}
{pill}
{change}
{average}
{battery}
{clock}
{date_line}
{value}
{age}
{status}
</Scene>
</WatchFace>
'''

# ---- images (transparent PNGs, drawn with headless Chrome; committed, so a machine without Chrome keeps them) ----
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
TIP, BASE = R - CH_W / 2 - 3, R - CH_W / 2 - 15
HALF = BASE * math.sin(math.radians(3.4))
IMAGES = {
    # notch across the bar + light pointer from the inside, at 12 o'clock (rotated by the face)
    "pointer": (450, 450, f'<rect x="223" y="{C - R - CH_W / 2 - 2}" width="4" height="{CH_W + 4}" fill="#000"/>'
                          f'<path d="M225 {C - TIP} L{225 - HALF:.1f} {C - BASE} L{225 + HALF:.1f} {C - BASE} Z" fill="#F1E2E6"/>'),
    "shoe": (34, 34, '<g transform="scale(1.4167)">'
                     '<path d="M2.5 17.5V10.4a1.6 1.6 0 0 1 .9-1.4l3.3-1.7a1 1 0 0 1 1.3.4l1.2 2 1.9-.9a1 1 0 0 1 1.3.4l1.4 2.6 '
                     '3.9 1c1.9.5 3.3 1.6 3.3 3.4v1.3z" fill="#F1E2E6"/>'
                     '<path d="M2.5 19.6h19" stroke="#F1E2E6" stroke-width="1.8" stroke-linecap="round"/>'
                     '<path d="M9.6 13.2l1.4-.7M11.4 15l1.4-.7" stroke="#000" stroke-width="1.2" stroke-linecap="round"/></g>'),
}


def draw_images(res_dir):
    import subprocess, tempfile
    if not os.path.exists(CHROME):
        print("Chrome not found — keeping the committed images"); return
    os.makedirs(res_dir, exist_ok=True)
    for name, (w, h, body) in IMAGES.items():
        with tempfile.TemporaryDirectory() as tmp:
            page = os.path.join(tmp, "i.html")
            with open(page, "w") as f:
                f.write(f'<html><body style="margin:0;background:transparent"><svg width="{w}" height="{h}" '
                        f'viewBox="0 0 {w} {h}" xmlns="http://www.w3.org/2000/svg">{body}</svg></body></html>')
            subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=1",
                            "--default-background-color=00000000", f"--window-size={w},{h}",
                            f"--screenshot={os.path.join(res_dir, name + '.png')}", "file://" + page],
                           check=True, capture_output=True)
        print("drew", name)


draw_images(os.path.join(os.path.dirname(os.path.abspath(__file__)), "src/main/res/drawable-nodpi"))

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "src/main/res/raw/watchface.xml")
os.makedirs(os.path.dirname(out), exist_ok=True)
with open(out, "w") as f:
    f.write(face)
print("wrote", out)
