"""Generate the centre "+" publish icon and the two-person friends icon."""

from PIL import Image, ImageDraw

SIZE = 81
SCALE = 4
CANVAS = SIZE * SCALE
WIDTH = int(5.5 * SCALE)

GRAY = (155, 139, 147, 255)
PINK = (255, 92, 147, 255)
PINK_LIGHT = (255, 179, 205, 255)


def canvas():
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


def draw_publish(color):
    """实心圆 + 白色加号：在 tabBar 里读作居中的发布按钮。"""
    image, draw = canvas()
    circle_color = PINK_LIGHT if color == GRAY else PINK
    draw.ellipse(
        [int(10 * SCALE), int(10 * SCALE), int(71 * SCALE), int(71 * SCALE)],
        fill=circle_color,
    )
    white = (255, 255, 255, 255)
    line(draw, [(25, 40.5), (56, 40.5)], white, WIDTH * 1.15)
    line(draw, [(40.5, 25), (40.5, 56)], white, WIDTH * 1.15)
    return image


def draw_friend(color):
    """两个人形：左后人形较淡，右前人形实线。"""
    image, draw = canvas()
    # 后面的人
    circle(draw, 30, 31, 9.5, color, WIDTH * 0.85)
    draw.arc(
        [int(13 * SCALE), int(45 * SCALE), int(47 * SCALE), int(74 * SCALE)],
        start=190,
        end=350,
        fill=color,
        width=int(WIDTH * 0.85),
    )
    # 前面的人
    circle(draw, 51, 29, 10.5, color, WIDTH)
    draw.arc(
        [int(32 * SCALE), int(44 * SCALE), int(70 * SCALE), int(76 * SCALE)],
        start=190,
        end=350,
        fill=color,
        width=int(WIDTH),
    )
    return image


OUT = r"D:\project-softweare\exp_5\src\miniapp\src\static\tabbar"
for name, factory in {"publish": draw_publish, "friend": draw_friend}.items():
    for suffix, color in (("", GRAY), ("-active", PINK)):
        image = factory(color).resize((SIZE, SIZE), Image.LANCZOS)
        path = f"{OUT}\\{name}{suffix}.png"
        image.save(path, "PNG")
        print("wrote", path)
