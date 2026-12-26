"""Offline build. Python 3.10+, JDK 25, installed Minecraft 26.4 + Fabric Loader 0.20.1.

python -B build.py --minecraft /path/to/.minecraft --java-home /path/to/jdk-25
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import struct
import zlib
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parent


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def classpath(game, profile):
    """Support merged launcher profiles and Fabric profiles inheriting vanilla."""
    libs = game / "libraries"
    entries = []
    loader = False
    seen = set()
    while profile:
        if profile in seen:
            raise ValueError(f"Version inheritance cycle: {profile}")
        seen.add(profile)
        version = game / "versions" / profile
        info = read_json(version / (profile + ".json"))
        client = version / (profile + ".jar")
        if client.is_file():
            entries.append(client)
        for lib in info["libraries"]:
            name = lib["name"]
            if ":natives-" in name:
                continue
            loader |= name == "net.fabricmc:fabric-loader:0.20.1"
            path = lib.get("downloads", {}).get("artifact", {}).get("path")
            if not path:
                group, artifact, ver, *classifier = name.split(":")
                filename = "-".join([artifact, ver, *classifier]) + ".jar"
                path = Path(group.replace(".", "/")) / artifact / ver / filename
            f = libs / path
            if f.is_file():
                entries.append(f)
            elif name.startswith(("net.fabricmc:", "org.ow2.asm:")):
                raise FileNotFoundError(f"Missing Fabric dependency: {f}")
        profile = info.get("inheritsFrom")
    if not loader:
        raise ValueError("Select an installed Fabric Loader 0.20.1 profile with --profile")
    return os.pathsep.join(p.as_posix() for p in dict.fromkeys(entries))


def emblems(classes):
    """One original material atlas for the garments, armor and flowers. No game art is copied."""
    def chunk(kind, data):
        return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data))
    colors = bytes.fromhex("""
        203342 405664 aabcc1 f3f6e9
        154451 148291 42c4bf b0f3e9
        162753 2450a0 568bef cceafa
        935524 d38725 fdc546 fff1a6
        33491e 6c963d 9c1627 f4382b
        472752 7c429b c98cdc 3cb8b5
        553624 995230 10151d 641623
        515b69 8291a1 c0cdd4 e6ebee""")
    data=bytearray()
    for y in range(256):
        data.append(0)
        for x in range(256):
            i=((y//32)*4+x//64)*3
            # Slightly varied one-pixel facets keep the relief readable in side light.
            h=(x*167+y*251+x*y*47)%113
            delta=[-13,-7,-5,0,0,0,4,6,10][h%9]
            data.extend(max(0,min(255,c+delta)) for c in colors[i:i+3])
            data.append(255)
    png=bytes.fromhex("89504e470d0a1a0a")+chunk(b"IHDR", struct.pack(">IIBBBBB",256,256,8,6,0,0,0))
    png+=chunk(b"IDAT",zlib.compress(data,9))+chunk(b"IEND",b"")
    path="assets/fangkuai_duel/textures/entity/workshop.png"
    (classes/path).parent.mkdir(parents=True,exist_ok=True)
    (classes/path).write_bytes(png)
    yield path

    # A second material, using the same 1px scale as the golem. The row below the
    # solid swatches is reserved for the UV nets of the articulated diamond plates.
    plate=data[:(256*4+1)*64]+bytearray((256*4+1)*192)
    colors=bytes.fromhex("102535 10445d 116980 149397 22bcb7 49ded3 8ff4e1 e0fff7 41576c a7ced0")
    def pixels(x,y,rows):
        for r,row in enumerate(rows):
            for c,code in enumerate(row):
                p=(y+r)*1025+1+(x+c)*4
                shade=int(code)*3
                plate[p:p+4]=colors[shade:shade+3]+b"\xff"
    def armor(u,v,depth,front,side=None,back=None):
        w,h=len(front[0]),len(front)
        if side is None:
            side=[s[:depth] if w>=depth else s+s[-1]*(depth-w) for s in front]
        if back is None:
            back=[s[::-1] for s in front]
        for rows,size in ((side,depth),(front,w),(back,w)):
            assert len(rows)==h and all(len(row)==size for row in rows),(u,v,rows)
        pixels(u+depth,v,["5"*w+"2"*w if i==0 else "4"*w+"1"*w for i in range(depth)])
        for rows in (side,front,[s[::-1] for s in side],back):
            pixels(u,v+depth,rows)
            u+=len(rows[0])
    # Separate shoulder cap and wrist guard.
    armor(70,70,10,["4566554","5676544","5755443","4544333","3433322","2232221"],
          ["3456655443","4567655443","4655544332","3544433322","2333332221","1222221111"])
    # Low ankle, heel and toe, lit from the same side as the shoulder.
    armor(110,70,6,["3444433","4554432","3443332","2232221"],
          ["345443","455443","344332","222221"])
    armor(140,70,2,["4565543","3554433","2222221"],["45","34","22"])
    armor(170,70,7,["23332","35443","34432","23322","11221"])
    # Cuirass, folded collar and lower rim. Keep the centre quiet under the long nose.
    armor(2,92,13,[
        "4455543211112345554",
        "5665544321123445544",
        "6555444432234444443",
        "5544444443444444433",
        "5444444444444444333",
        "4444443334333333333",
        "3444433334333333322",
        "2333333334333333222"],
        ["3345555554433",
         "3455544444332",
         "3444444443332",
         "3444444433332",
         "3344443333332",
         "3333333333322",
         "2333333333222",
         "2333333333222"])
    # Continue the diamond facets down the V, keeping the belt line darker.
    armor(2,146,8,["233221122332","456544344543"],["22222111","45543332"])
    armor(48,146,8,["46554444543","34544433332"],["45444333","34433322"])
    armor(92,146,8,["23444332"],["23333322"])
    armor(130,146,8,["12321"],["12222221"])
    # A green turtle shell with a narrow rim, irregular scutes and a raised crown.
    colors=bytes.fromhex("122f25 1f4d33 2d6b40 43874b 63a452 82bf5d a4d26a c4e58b")
    armor(2,122,10,["2344234432","3565356543","2454234432","1121111211"],
          ["2344245432","3565356543","2443244432","1121111211"])
    armor(46,122,8,["34544533"],["34435433"])
    pixels(54,122,["22443422","34653443","35542453","22234222",
                   "34556533","25445443","32423233","23322322"])
    armor(84,122,1,["346434543","234323432","112111211"])
    armor(110,122,6,["4","3","1"],["354233","243343","111121"])
    # Small gold clasp at the front of the belt.
    colors=bytes.fromhex("612e15 854214 a8661a d39629 f0b83c ffd465 ffed9a fff7ce")
    armor(162,146,1,["654","432"],["4","2"])
    path="assets/fangkuai_duel/textures/entity/diamond_guard.png"
    png=bytes.fromhex("89504e470d0a1a0a")+chunk(b"IHDR",struct.pack(">IIBBBBB",256,256,8,6,0,0,0))
    (classes/path).write_bytes(png+chunk(b"IDAT",zlib.compress(plate,9))+chunk(b"IEND",b""))
    yield path

    # Ranks 2-4 only. Leave the first atlas slot empty for the vanilla nitwit.
    palettes = [
        "133443 184357 235d70 347e94 529ab0 7bc7ce a4edf2 e2f7f1",
        "552c21 7c4225 a65929 c57b38 d59541 eab664 f8ca6a ffe4a2",
        "331f3c 48274c 603465 78467c 995f91 c98cac eab45e ffe296",
    ]
    extras = "352220 553127 794635 a5663d ce9255 185d46 37b578 8be29a d8c4a1"
    w,h=128,256
    pixels=bytearray(w*h*4)
    for grade,tones in enumerate(palettes,2):
        dyes=[bytes.fromhex(c) for c in (tones+' '+extras).split()]
        def pixel(x,y,d):
            ix=((grade-1)*64+y)*w+x
            jitter=(x*29+y*37+x*y*5)%11-5
            pixels[ix*4:ix*4+4]=bytes(max(0,min(255,n+jitter)) for n in dyes[d])+b'\xff'
        def cloth(x,y,width,height,color):
            for dy in range(height):
                for dx in range(width):
                    pixel(x+dx,y+dy,color(dx,dy) if callable(color) else color)
        def pattern(x,y,rows,inks):
            for j,line in enumerate(rows):
                for i,c in enumerate(line):
                    if c!='.': pixel(x+i,y+j,inks[c])
        # Side and back drape, shadow at the seam, stitched collar and hem.
        cloth(0,0,56,52,2)
        for start,width in [(0,12),(12,16),(28,12),(40,16)]:
            front=start==12
            for y in range(40):
                for x in range(width):
                    k=min(x,width-x-1)
                    d=1 if k==0 else 2 if k==1 else 3
                    if y>24 and k in (3,6): d-=1
                    if (y//4+x//2*3)%5==1 and k>1: d+=1
                    if y in (0,1): d=1 if y==1 else 2
                    if y>=36:d=(1,5,2,0)[y-36]
                    if y==35 and k%4==1: d=5
                    if front:
                        if y<8 and k>=y+2:d=16 if y>=2 else 9
                        if k in (y+1,y+2) and y<=6: d=1 if k==y+1 else 5
                        if y>5 and k==7:d=1 if x==8 else 4
                        if grade==4 and k==2 and y>22 and y<35:d=6 if y%4 else 4
                        if 1<y<19 and abs(x-(y*3//4-1))<=1:d=10 if x<(y*3//4) else 9
                    if 19<=y<=22:d=(8,11,10,8)[y-19]
                    if grade>=3 and y==36 and k%4==1:d=6
                    pixel(start+x,y+12,d)
        pattern(18,31,["gggg","gbbg","geeg","gggg"],dict(g=12,b=13,e=14))
        # Distinct stitched symbols below the folded hands, repeated on the back.
        motifs=[
            ["g.g.g",".gmg.","gmmmg",".gmg.","g.g.g"],
            [".ggg.","g...g","g.m.g","g...g",".ggg."],
            ["ggggg","gmmmg","ggggg",".gmg.","..g.."],
        ]
        for x,y in ((15,40),(46,20)):
            pattern(x,y,motifs[grade-2],dict(g=6,m=4))
        # Sleeves and a continuous band on the folded arms, matching the open combat pose.
        cloth(60,0,32,24,lambda x,y: 2+(x//3+y//5)%2 if y<9 else 1 if y in (9,19,23) else 5 if y==20 else 3 if x%8>1 else 2)
        cloth(92,0,32,16,lambda x,y: 8 if y>=14 else 9 if y>=12 or x%8==0 else 10)
        cloth(60,26,48,16,lambda x,y: 1 if y in (8,15) else 3 if (x//4+y//2)%4 else 2)
        for x in (68,81):
            cloth(x,26,3,16,lambda i,j: [1,5,1][i])
        cloth(74,26,4,16,1)
        cloth(75,26,2,16,2)
        cloth(62,44,16,8,9)
        pattern(64,46,["cccccc","cddddc","bbyybb","abggba","abbbba","aaaaaa"],dict(a=8,b=9,c=10,d=11,y=12,g=7))
    raw=b''.join(b'\0'+pixels[y*w*4:(y+1)*w*4] for y in range(h))
    path="assets/fangkuai_duel/textures/entity/market.png"
    png=bytes.fromhex("89504e470d0a1a0a")+chunk(b"IHDR", struct.pack(">IIBBBBB",w,h,8,6,0,0,0))
    (classes/path).write_bytes(png+chunk(b"IDAT",zlib.compress(raw,9))+chunk(b"IEND",b""))
    yield path

    # Use the same artwork in the mod list and on the project page.
    path = "assets/fangkuai_duel/badge.png"
    shutil.copyfile(ROOT / "docs" / "images" / "icon.png", classes / path)
    yield path


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--minecraft", type=Path, required=True, help="Root containing versions and libraries")
    cli.add_argument("--profile", default="26.4-Fabric 0.20.1", help="Installed version directory name")
    cli.add_argument("--java-home", type=Path, default=os.getenv("JAVA_HOME"), help="JDK 25 root, or use PATH")
    cli.add_argument("--out", type=Path, default=ROOT / "build/villagers-on-the-march-26.4.jar")
    args = cli.parse_args()
    search = str(args.java_home.expanduser().resolve() / "bin") if args.java_home else None
    javac, jar = (shutil.which(name, path=search) for name in ("javac", "jar"))
    if not javac or not jar:
        cli.error("Missing javac or jar. Set --java-home to JDK 25.")
    cp = classpath(args.minecraft.expanduser().resolve(), args.profile)
    out = args.out.expanduser().absolute()
    if out.suffix != ".jar" or (out.exists() and out.parent.resolve() != ROOT / "build"):
        cli.error("Specify a new .jar path. Only an existing build/ artifact can be replaced.")
    metadata = read_json(ROOT / "fabric.mod.json")
    configs = [c if isinstance(c, str) else c["config"] for c in metadata["mixins"]]
    sources = sorted(ROOT.glob("*.java"))
    with tempfile.TemporaryDirectory(prefix="fangkuai-duel-build-") as name:
        tmp = Path(name)
        classes = tmp / "classes"
        classes.mkdir()
        (tmp / "args").write_text(f'-classpath "{cp}"', encoding="utf-8")
        subprocess.run([javac, "-J-Dfile.encoding=UTF-8", "@args", "-proc:none", "--release",
                        "25", "-encoding", "UTF-8", "-d", "classes", *sources], cwd=tmp, check=True)
        files = sorted(f.relative_to(classes).as_posix() for f in (classes / "tv/duel").rglob("*.class"))
        files.extend(emblems(classes))
        for config in configs:
            data = read_json(ROOT / config)
            for side in ("mixins", "client", "server"):
                for mixin in data.get(side, []):
                    path = (data["package"] + "." + mixin).replace(".", "/") + ".class"
                    if path not in files:
                        raise ValueError(f"Missing mixin: {path}")
        resources = ["fabric.mod.json", *configs]
        if (ROOT / "LICENSE").is_file():
            resources.append("LICENSE")
        for resource in resources:
            shutil.copyfile(ROOT / resource, classes / resource)
        product = tmp / "duel.jar"
        subprocess.run([jar, "--create", "--file", product, "--date=2000-01-01T00:00:00Z",
                        *files, *resources], cwd=classes, check=True)
        with ZipFile(product) as archive:
            if archive.testzip() or set(archive.namelist()) != {*files, *resources, "META-INF/", "META-INF/MANIFEST.MF"}:
                raise ValueError("Unexpected or damaged jar entries")
        out.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(product, out)
    print(out)


if __name__ == "__main__":
    main()
