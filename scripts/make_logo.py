from PIL import Image, ImageDraw, ImageFont, ImageFilter
import math

S = 4  # supersample
def new(size, color=(0,0,0,0)):
    return Image.new("RGBA", (size*S, size*S), color)

def rr(d, box, r, fill, outline=None, width=0):
    x0,y0,x1,y1 = [v*S for v in box]
    d.rounded_rectangle((x0,y0,x1,y1), radius=r*S, fill=fill, outline=outline, width=width*S)

def font(sz, bold=True):
    p = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    return ImageFont.truetype(p, sz*S)

CRIM  = (214, 28, 52, 255)
CRIM2 = (150, 14, 34, 255)
WHITE = (255, 255, 255, 255)
PAPER = (247, 245, 240, 255)
INK   = (16, 16, 22, 255)

def mark(size=1024, scale=1.0, cx=512, cy=512):
    im = new(size)
    k = scale * size/1024
    ox = cx - 512*k; oy = cy - 512*k
    X = lambda x: (ox + x*k)*S
    Y = lambda y: (oy + y*k)*S
    L = lambda v: v*k*S

    # soft shadow under the sheet
    sh = new(size); sd = ImageDraw.Draw(sh)
    sd.rounded_rectangle((X(300),Y(350),X(724),Y(820)), radius=L(36), fill=(0,0,0,160))
    sh = sh.filter(ImageFilter.GaussianBlur(L(22)))
    im.alpha_composite(sh)
    d = ImageDraw.Draw(im)

    # sheet with folded top-right corner
    r = L(36); fold = L(120)
    x0,y0,x1,y1 = X(300),Y(340),X(724),Y(810)
    d.rounded_rectangle((x0,y0,x1,y1), radius=r, fill=PAPER)
    # cut the corner (paint background-transparent triangle by erasing)
    mask = Image.new("L", im.size, 0); md = ImageDraw.Draw(mask)
    md.polygon([(x1-fold,y0-2),(x1+2,y0-2),(x1+2,y0+fold)], fill=255)
    cut = im.copy(); 
    px = im.load()
    alpha = im.getchannel("A")
    # remove corner pixels belonging to the paper only (within triangle)
    a2 = Image.composite(Image.new("L", im.size, 0), alpha, mask)
    im.putalpha(a2)
    d = ImageDraw.Draw(im)
    d.polygon([(x1-fold,y0),(x1,y0+fold),(x1-fold,y0+fold)], fill=(214,208,198,255))

    # red PDF band
    bx0,by0,bx1,by1 = x0,Y(560),x1,Y(690)
    d.rectangle((bx0,by0,bx1,by1), fill=CRIM)
    f = font(int(108*k))
    txt = "PDF"
    tb = d.textbbox((0,0), txt, font=f)
    tw, th = tb[2]-tb[0], tb[3]-tb[1]
    d.text(((bx0+bx1)/2 - tw/2 - tb[0], (by0+by1)/2 - th/2 - tb[1]), txt, font=f, fill=WHITE)

    # text lines
    for i,w in enumerate([240,190]):
        d.rounded_rectangle((X(340),Y(430+i*52),X(340+w),Y(456+i*52)), radius=L(13), fill=(205,200,190,255))
    d.rounded_rectangle((X(340),Y(735),X(560),Y(757)), radius=L(11), fill=(205,200,190,255))

    # fedora: brim (back), crown, band, brim (front)
    d.ellipse((X(236),Y(300),X(788),Y(372)), fill=CRIM2)
    d.rounded_rectangle((X(340),Y(150),X(684),Y(338)), radius=L(78), fill=CRIM)
    d.rectangle((X(340),Y(250),X(684),Y(338)), fill=CRIM)
    d.ellipse((X(452),Y(148),X(572),Y(214)), fill=CRIM2)       # crown dent
    d.rectangle((X(340),Y(262),X(684),Y(312)), fill=INK)        # band
    d.ellipse((X(236),Y(292),X(788),Y(364)), fill=CRIM)         # brim top surface
    d.arc((X(236),Y(292),X(788),Y(364)), 0, 180, fill=(255,130,145,255), width=int(L(5)))
    # redraw crown base over brim centre so hat reads as sitting on brim
    d.rounded_rectangle((X(340),Y(150),X(684),Y(330)), radius=L(78), fill=CRIM)
    d.rectangle((X(340),Y(250),X(684),Y(330)), fill=CRIM)
    d.ellipse((X(452),Y(148),X(572),Y(214)), fill=CRIM2)
    d.rectangle((X(340),Y(262),X(684),Y(312)), fill=INK)
    return im.resize((size,size), Image.LANCZOS)

def bg(size=1024):
    im = Image.new("RGB",(size,size),(11,11,15))
    px = im.load()
    cx,cy = size*0.5,size*0.42
    for y in range(size):
        for x in range(size):
            dist = math.hypot(x-cx,y-cy)/(size*0.75)
            t = max(0,min(1,dist))
            r = int(70*(1-t)+11*t); g=int(8*(1-t)+11*t); b=int(18*(1-t)+15*t)
            px[x,y]=(r,g,b)
    return im.convert("RGBA")

# icon-background
bg(1024).save("assets/icon-background.png")
# icon-foreground (adaptive: keep inside safe zone => scale 0.92)
fg = mark(1024, scale=0.92)
fg.save("assets/icon-foreground.png")
# icon-only = composite
full = bg(1024); full.alpha_composite(mark(1024, scale=1.0)); full.convert("RGB").save("assets/icon-only.png")

# splash
def splash(path, bgcol):
    W=2732
    im = Image.new("RGBA",(W,W),bgcol)
    m = mark(1024, scale=1.0).resize((900,900), Image.LANCZOS)
    im.alpha_composite(m, ((W-900)//2, (W-900)//2-170))
    d = ImageDraw.Draw(im)
    f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 150)
    t="PDF MAFIA"; tb=d.textbbox((0,0),t,font=f)
    d.text(((W-(tb[2]-tb[0]))/2 - tb[0], (W//2)+330), t, font=f, fill=(247,245,240,255))
    f2 = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 62)
    t2="view  ·  edit  ·  compress  ·  crop"; tb=d.textbbox((0,0),t2,font=f2)
    d.text(((W-(tb[2]-tb[0]))/2 - tb[0], (W//2)+540), t2, font=f2, fill=(214,28,52,255))
    im.convert("RGB").save(path)
splash("assets/splash.png",(11,11,15,255))
splash("assets/splash-dark.png",(11,11,15,255))
print("ok")
