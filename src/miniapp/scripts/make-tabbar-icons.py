"""Generate the four tabBar icon pairs (normal / active) for the miniapp.

Each icon is drawn at 4x and downsampled with Lanczos so the strokes stay smooth
at WeChat's 81x81 tabBar size. Simple line icons: home, search, plus, profile.
"""

from PIL import Image, ImageDraw

SIZE = 81
SCALE = 4
CANVAS = SIZE * SCALE

GRAY = (155, 139, 147, 255)
PINK = (255, 92, 147, 255)
WIDTH = int(5.5 * SCALE)


def canvas() -> tuple[Image.Image, ImageDraw.ImageDraw]:
    image = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    return image, ImageDraw.Draw(image)


def pts(points):
    return [(int(round(x * SCALE)), int(round(y * SCALE))) for x, y in points]


def line(draw, points, color, width=WIDTH):
    draw.line(pts(points), fill=color, width=int(width), joint="curve")


def circle(draw, cx, cy, r, color, width=WIDTH):
    draw.ellipse(
        [int((cx - r) * SCALE), int((cy - r) * SCALE), int((cx + r) * SCALE), int((cy + r) * SCALE)],
        outline=color,
        width=int(width),
    )


def draw_home(color):
    image, draw = canvas()
    line(draw, [(14, 40), (40.5, 17), (67, 40)], color)
    line(draw, [(21, 40), (21, 65), (60, 65), (60, 40)], color)
    line(draw, [(34, 65), (34, 51), (47, 51), (47, 65)], color, WIDTH * 0.8)
    return image


def draw_search(color):
    image, draw = canvas()
    circle(draw, 35, 34, 16, color)
    line(draw, [(47, 46), (63, 62)], color)
    return image


def draw_publish(color):
    image, draw = canvas()
    line(draw, [(22, 40.5), (59, 40.5)], color)
    line(draw, [(40.5, 22), (40.5, 59)], color)
    return image


def draw_profile(color):
    image, draw = canvas()
    circle(draw, 40.5, 28, 12.5, color)
    draw.arc(
        [int(20 * SCALE), int(46 * SCALE), int(61 * SCALE), int(84 * SCALE)],
        start=180,
        end=360,
        fill=color,
        width=int(WIDTH),
    )
    return image


ICONS = {
    "home": draw_home,
    "search": draw_search,
    "publish": draw_publish,
    "profile": draw_profile,
}

OUT = r"D:\project-softweare\exp_5\src\miniapp\src\static\tabbar"
for name, factory in ICONS.items():
    for suffix, color in (("", GRAY), ("-active", PINK)):
        image = factory(color).resize((SIZE, SIZE), Image.LANCZOS)
        path = f"{OUT}\\{name}{suffix}.png"
        image.save(path, "PNG")
        print("wrote", path)
