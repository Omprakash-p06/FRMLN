"""Rebuild the signed direction tables and audit their packed float32 values."""
from hashlib import sha256
from pathlib import Path
import json
import struct

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/assets/luts"
SCRATCH = ROOT / "build/direction"
N = 33


def clamp(v):
    return max(0, min(1, v))


def recipe(name, r, g, b):
    if name == "MONO":
        return (0, 0, 0)
    if name == "NEUT":
        return tuple(.98*x for x in (r, g, b))
    w = clamp(3*(r-g))*clamp(4*(g-b))
    j = clamp(2*(g-max(r, b)))
    return tuple((.81+.15*w-.18*j)*x + (1-w)*bias + j*shift
                 for x, bias, shift in zip((r,g,b), (-.026,.006,.033), (.045,-.025,.060)))


def generate(name, p, m):
    path = SCRATCH / (name+".cube")
    axis = [2*i/(N-1)-1 for i in range(N)]
    rows = [recipe(name,r,g,b) for b in axis for g in axis for r in axis]
    with path.open("w", encoding="ascii", newline="\n") as target:
        target.write(f'TITLE "{name}"\nLUT_3D_SIZE 33\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n')
        for row in rows:
            target.write(" ".join(format(x,".17g") for x in row)+"\n")
    parsed = [tuple(map(float,line.split())) for line in path.read_text().splitlines()[4:]]
    assert len(parsed)==N**3 and parsed==rows
    blob = b"".join(struct.pack("<fff", *row) for row in parsed)
    for row, packed in zip(rows, struct.iter_unpack("<fff",blob)):
        assert all(abs(x)<=1 and abs(x-y)<=1e-6 for x,y in zip(row,packed))
    asset = name+".f32"
    (OUT/asset).write_bytes(blob)
    return dict(version=1,title=name,p=p,m=m,domain=[0,1],asset=asset,
                mixer=[.34,.56,.10] if name=="MONO" else [.2126729,.7151522,.0721749],
                sha256=sha256(blob).hexdigest())


if __name__=="__main__":
    for folder in (OUT,SCRATCH):
        folder.mkdir(exist_ok=True,parents=True)
    catalog = [generate(*args) for args in [("NEUT",1.24,.180),("CHRM",1.13,.205),("MONO",1.43,.160)]]
    (OUT/"looks.json").write_bytes((json.dumps(catalog,indent=2)+"\n").encode())
    print("3 x 35937 signed directions verified")
