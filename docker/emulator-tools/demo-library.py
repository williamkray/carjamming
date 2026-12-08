"""Generate a fictional demo music library for screenshots: covers (PIL, Noto Sans) and a shell
script that encodes the tracks with the ffmpeg inside the jellyfin/jellyfin image:

    python3 -I docker/emulator-tools/demo-library.py
    docker run --rm --user "$(id -u):$(id -g)" --entrypoint /bin/bash \
      -v /tmp/carjam-demo/media:/media -v /tmp/carjam-demo/encode.sh:/encode.sh:ro jellyfin/jellyfin /encode.sh

Then serve /tmp/carjam-demo/media with a throwaway Jellyfin (e.g. -p 8098:8096) and sign in from the
emulator at http://10.0.2.2:8098. All names and artwork are made up."""
import random, pathlib, shlex
from PIL import Image, ImageDraw, ImageFilter, ImageFont
random.seed(7)
out = pathlib.Path('/tmp/carjam-demo/media')
F = '/usr/share/fonts/noto/'
albums = [
    ("Marigold Static", "Low Tide Radio", ["Signal Fade", "Harbour Lights", "Low Tide", "Antenna Song", "Static Bloom"]),
    ("The Overpass Choir", "Night Drive Signals", ["Exit 42", "Sodium Glow", "Night Drive", "Overpass", "Rear View", "Last Toll"]),
    ("Juniper Vale", "Citrus & Chrome", ["Citrus", "Chrome Hearts", "Sunroof", "Lemon Sky", "Polished"]),
    ("Odd Weather", "Paper Satellites", ["Paper Satellites", "Drizzle Theory", "Orbit", "Cloud Atlas Blues", "Low Pressure"]),
    ("Harbor Lights Ensemble", "Slow Lanes", ["Slow Lane", "Merge", "Cruise Control", "Rest Stop", "Long Haul", "Homeward"]),
    ("Kestrel & The Fog", "Velvet Mileage", ["Velvet", "Odometer", "Fog Lights", "Mile Marker", "Kestrel"]),
    ("Analog Garden", "Morning Commute", ["7:42", "Green Wave", "Coffee Cup Holder", "Traffic Report", "Arrival"]),
    ("Neon Orchard", "Glass Highways", ["Glass Highway", "Neon Orchard", "Prism", "Reflector", "Afterglow", "Night Market"]),
]
palettes = [((255,140,66),(255,61,104)), ((40,24,90),(0,180,216)), ((255,214,10),(255,105,180)), ((72,52,212),(140,200,255)),
            ((0,109,119),(131,197,190)), ((88,24,69),(199,0,57)), ((38,70,83),(233,196,106)), ((255,0,110),(58,134,255))]
def cover(path, title, artist, pal, seed):
    r = random.Random(seed); W = 800
    img = Image.new('RGB', (W, W)); d = ImageDraw.Draw(img)
    a, b = pal
    for y in range(W):  # vertical gradient
        t = y / W; d.line([(0, y), (W, y)], fill=tuple(int(a[i] + (b[i]-a[i]) * t) for i in range(3)))
    layer = Image.new('RGBA', (W, W)); ld = ImageDraw.Draw(layer)
    for _ in range(7):  # soft circles
        x, y, s = r.randint(-100, W), r.randint(-100, W), r.randint(120, 420)
        c = tuple(r.randint(150, 255) for _ in range(3)) + (r.randint(40, 110),)
        ld.ellipse([x, y, x+s, y+s], fill=c)
    img = Image.alpha_composite(img.convert('RGBA'), layer.filter(ImageFilter.GaussianBlur(18))).convert('RGB')
    d = ImageDraw.Draw(img)
    ft, fa = ImageFont.truetype(F+'NotoSans-Bold.ttf', 64), ImageFont.truetype(F+'NotoSans-Regular.ttf', 40)
    d.text((48, W-170), title, font=ft, fill=(255,255,255)); d.text((50, W-90), artist, font=fa, fill=(255,255,255,230))
    img.save(path, quality=90)
lines = ['set -e', 'FF=/usr/lib/jellyfin-ffmpeg/ffmpeg']
for i, (artist, album, tracks) in enumerate(albums):
    adir = out / artist / album; adir.mkdir(parents=True, exist_ok=True)
    cover(adir / 'cover.jpg', album, artist, palettes[i], i)
    year = 2018 + i
    for n, title in enumerate(tracks, 1):
        f1, f2 = random.choice([196, 220, 247, 262, 294, 330]), random.choice([392, 440, 494, 523])
        dur = random.randint(150, 260)
        dst = f'/media/{artist}/{album}/{n:02d} {title}.mp3'
        meta = ['-metadata', f'title={title}', '-metadata', f'artist={artist}', '-metadata', f'album_artist={artist}',
                '-metadata', f'album={album}', '-metadata', f'track={n}/{len(tracks)}', '-metadata', f'date={year}', '-metadata', 'genre=Demo']
        cmd = ['$FF', '-nostdin', '-loglevel', 'error', '-y', '-f', 'lavfi', '-i', f'sine=frequency={f1}:duration={dur}',
               '-f', 'lavfi', '-i', f'sine=frequency={f2}:duration={dur}', '-filter_complex',
               f'[0][1]amix=inputs=2,volume=0.15,afade=t=in:d=3,afade=t=out:st={dur-4}:d=4', '-ac', '2', '-b:a', '96k'] + meta + [dst]
        lines.append(' '.join(c if c == '$FF' else shlex.quote(c) for c in cmd))
pathlib.Path('/tmp/carjam-demo/encode.sh').write_text('\n'.join(lines) + '\n')
print(sum(len(t) for _,_,t in albums), 'tracks in', len(albums), 'albums')
