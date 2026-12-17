#!/usr/bin/env python3
"""
M20d: generates the LinxLogger watch face (Watch Face Format v1) — src/main/res/raw/watchface.xml.
Edit this file, not the XML. Layout = design G from the sketches (= D with bigger numbers and a big, low clock; docs/milestones.md, M20d):
clock and "date · steps" on top, glucose value + trend arrow + reading age in the middle, the 3-hour graph
across the lower half, four thin arcs on the upper rim (15-min change, 24 h time in range, 24 h average, battery).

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
LABEL_R = {-61: 168, 61: 168, -84: 172, 84: 172}   # label angle → radius of the arc's number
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


def condition(cases, default=""):
    """cases = [(expression, xml)] — the first true one is drawn; default otherwise."""
    exprs = "".join(f'<Expression name="c{i}"><![CDATA[{e}]]></Expression>' for i, (e, _) in enumerate(cases))
    compares = "".join(f'<Compare expression="c{i}">{x}</Compare>' for i, (_, x) in enumerate(cases))
    d = f"<Default>{default}</Default>" if default else ""
    return f"<Condition><Expressions>{exprs}</Expressions>{compares}{d}</Condition>"


def label_pos(angle):
    return pt(LABEL_R[angle], angle)


def arc_label(angle, color, template, params, caption):
    x, y = label_pos(angle)
    return (text(x - 42, y - 22, 84, 27, 23, color, template, params, weight="BOLD")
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


def gauge_box(lo, hi, label_angle):
    """Tap area of a rim gauge = everything it draws (the watch clips a slot's drawing to this box):
    the arc incl. its stroke and round caps, plus the number and caption under it."""
    pts = [pt(r, a) for a in range(lo, hi + 1) for r in (R - ARC_W, R + ARC_W)]
    lx, ly = label_pos(label_angle)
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


def coloured_text(angle, colours, caption, no_data_when):
    cases = [(no_data_when, arc_label(angle, NO_DATA, "%s", ["[COMPLICATION.TEXT]"], caption))]
    cases += [(e, arc_label(angle, c, "%s", ["[COMPLICATION.TEXT]"], caption)) for e, c in colours]
    return condition(cases)


def empty_gauge(angle, lo, hi, caption):
    return arc(lo, hi, TRACK) + arc_label(angle, NO_DATA, "--", [], caption)


# 24 h time in range, left lower, 0–100 %
TIR_LO, TIR_HI, TIR_MID = -100, -64, -84   # MID = label angle
TIR_COLOURS = [(f"{VAL} < 50", RED), (f"{VAL} < 70", YELLOW), ("1 == 1", GREEN)]
tir = slot(1, "Time in range", "TirComplication", "RANGED_VALUE", {
    "RANGED_VALUE": arc(TIR_LO, TIR_HI, TRACK) + gauge_fill_up_left(TIR_LO, TIR_HI, TIR_COLOURS, 0, 100)
                    + coloured_text(TIR_MID, TIR_COLOURS, "TIR", no_data(0)),
    "EMPTY": empty_gauge(TIR_MID, TIR_LO, TIR_HI, "TIR"),
}, gauge_box(TIR_LO, TIR_HI, TIR_MID))

# 15-min change, left upper, −3…+3 with 0 in the middle (6° per mmol/L); bands = the phone's DeltaBand
CH_LO, CH_HI, CH_MID = -58, -22, -40
CH_LABEL = -61   # the number sits below the arc middle, clear of the big clock
DEG = (CH_HI - CH_LO) / 6
CH_COLOURS = [
    (f"{VAL} > 2.5", VERY_FAST), (f"{VAL} > 1.5", ORANGE), (f"{VAL} > 0.5", YELLOW),
    (f"{VAL} < -1.5", VERY_FAST), (f"{VAL} < -1.0", ORANGE), (f"{VAL} < -0.5", YELLOW), ("1 == 1", GREEN),
]
ch_fill = condition(
    [(f"{VAL} == 0", NOTHING)]
    + [(f"({e}) && {VAL} > 0", arc(CH_MID, CH_HI, c, end_expr=f"{CH_MID} + {DEG} * {VAL}")) for e, c in CH_COLOURS]
    + [(f"({e}) && {VAL} < 0", arc(CH_LO, CH_MID, c, start_expr=f"{CH_MID} + {DEG} * {VAL}")) for e, c in CH_COLOURS]
)
zx1, zy1 = pt(R - 10, CH_MID)
zx2, zy2 = pt(R + 6, CH_MID)
zero_mark = (f'<PartDraw x="0" y="0" width="450" height="450"><Line startX="{zx1:.1f}" startY="{zy1:.1f}" '
             f'endX="{zx2:.1f}" endY="{zy2:.1f}"><Stroke color="{CAPTION}" thickness="2"/></Line></PartDraw>')
change = slot(2, "15-min change", "ChangeComplication", "RANGED_VALUE", {
    "RANGED_VALUE": arc(CH_LO, CH_HI, TRACK) + ch_fill + zero_mark
                    + coloured_text(CH_LABEL, CH_COLOURS, "15 min", f"{VAL} == 0"),
    "EMPTY": empty_gauge(CH_LABEL, CH_LO, CH_HI, "15 min") + zero_mark,
}, gauge_box(CH_LO, CH_HI, CH_LABEL))

# 24 h average, right upper, 3–10 mmol/L (the phone's averages bar colours)
AV_LO, AV_HI, AV_MID = 22, 58, 40
AV_LABEL = 61
AV_COLOURS = [(f"{VAL} < 5", GREY), (f"{VAL} < 6", GREEN), (f"{VAL} < 9", YELLOW), ("1 == 1", GREY)]
AV_TEXT = [(f"{VAL} < 5", MUTED), (f"{VAL} < 6", GREEN), (f"{VAL} < 9", YELLOW), ("1 == 1", MUTED)]
average = slot(3, "Average 24 h", "AverageComplication", "RANGED_VALUE", {
    "RANGED_VALUE": arc(AV_LO, AV_HI, TRACK) + gauge_fill_up_right(AV_LO, AV_HI, AV_COLOURS, 3, 10)
                    + coloured_text(AV_LABEL, AV_TEXT, "Ø 24 h", no_data(3)),
    "EMPTY": empty_gauge(AV_LABEL, AV_LO, AV_HI, "Ø 24 h"),
}, gauge_box(AV_LO, AV_HI, AV_LABEL))

# watch battery, right lower — the watch's own data, not a slot
BA_LO, BA_HI, BA_MID = 64, 100, 84
battery = (
    f'<Group name="battery" x="0" y="0" width="450" height="450">{AMBIENT_HIDE}'
    + arc(BA_LO, BA_HI, TRACK)
    + arc(BA_LO, BA_HI, MAUVE, start_expr=f"{BA_HI} - {(BA_HI - BA_LO) / 100} * [BATTERY_PERCENT]")
    + arc_label(BA_MID, MAUVE, "%s%%", ["[BATTERY_PERCENT]"], "battery")
    + "</Group>"
)

# ---- glucose value, age, graph --------------------------------------------------------------------------------
VALUE_BOX = (40, 194, 270, 76)     # text ends at x = 310; the age starts right of it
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
    "SHORT_TEXT": text(318, 226, 110, 30, 20, MUTED, "%s", ["[COMPLICATION.TEXT]"], align="START"),
}, (316, 220, 114, 40))

GRAPH = (0, 278, 450, 164)   # = GraphComplication's WIDTH/HEIGHT and SLOT_TOP (wear app) — change both together
# SMALL_IMAGE (photo kind), not PHOTO_IMAGE: the Galaxy Watch refuses PHOTO_IMAGE as a default data type.
graph = slot(6, "3-hour graph", "GraphComplication", "SMALL_IMAGE", {
    "SMALL_IMAGE": f'<PartImage x="{GRAPH[0]}" y="{GRAPH[1]}" width="{GRAPH[2]}" height="{GRAPH[3]}">'
                   f'<Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>',
}, GRAPH)   # the whole graph area: the watch clips a slot to its box

# ---- clock and date --------------------------------------------------------------------------------------------
# lowered from the top edge (clear of the rim arcs and the watch's status icons)
clock = (f'<DigitalClock x="0" y="66" width="450" height="100">'
         f'<TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="0" y="0" width="450" height="100">'
         f'{font(86, TEXT, "MEDIUM")}</Font></TimeText></DigitalClock>')
# "Sat 12 ·" | "1,183 steps" — two texts meeting near the centre, so the steps can be bold and bright
date_line = (text(0, 166, 219, 28, 20, MUTED, "%s %s  ·", ["[DAY_OF_WEEK_S]", "[DAY]"], align="END", ambient_hide=True)
             + text(227, 166, 223, 28, 20, TEXT, "%s steps", ["[STEP_COUNT]"], align="START", weight="SEMI_BOLD",
                    ambient_hide=True))

face = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by watchface/make_watchface.py — edit that, not this file. -->
<WatchFace width="450" height="450" clipShape="CIRCLE">
<Metadata key="CLOCK_TYPE" value="DIGITAL"/>
<Metadata key="PREVIEW_TIME" value="10:08:32"/>
<Scene backgroundColor="#FF000000">
{graph}
{tir}
{change}
{average}
{battery}
{clock}
{date_line}
{value}
{age}
</Scene>
</WatchFace>
'''

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "src/main/res/raw/watchface.xml")
os.makedirs(os.path.dirname(out), exist_ok=True)
with open(out, "w") as f:
    f.write(face)
print("wrote", out)
