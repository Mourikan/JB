#!/usr/bin/env python3
"""Captura de movimiento CMU (.bvh, 120 FPS) -> clips compactos a 30 FPS para el esqueleto de juego.

Uso: python3 tools/mocap/mocap_retarget.py [carpeta_de_bvh]
Lo que falte en la carpeta (por defecto tools/mocap/raw, fuera de git) se descarga del espejo de clips.json.

Cada hueso se guarda en el marco canónico del juego: +Y a lo largo del hueso, +Z al frente, +X a la izquierda. El
restPoseDelta de cada hueso (de la pose T del BVH a ese marco) se aplica aquí; el que va del marco canónico al hueso del
.glb lo calcula GltfBasketballAnimator con la pose de reposo del modelo.

Formato .mcp (little endian): "MCP2", u16 cuadros, u16 fps, y por cuadro 70 int16:
  19 giros locales de 3 (cuaternión sin su mayor componente, su índice en los bits bajos), centro de caderas xyz, velocidad xz,
  giro por segundo, tobillo izquierdo xyz, tobillo derecho xyz y una máscara: 1/2 pie izq/der apoyado, 4/8 bota izq/der.
Longitudes en unidades de pierna (muslo + tibia) / 8000; velocidades en piernas/s / 2000; giro en rad/s / 1000.
"""
import hashlib
import json
import os
import struct
import sys
import urllib.request
from multiprocessing import Pool

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "../../android/assets/mocap")
UNIT = 0.0254 / 0.45  # unidades CMU -> metros
FPS = 30

BONES = ["PELVIS", "SPINE", "CHEST", "NECK", "HEAD", "L_SHOULDER", "L_UPPER_ARM", "L_FOREARM", "L_HAND",
         "R_SHOULDER", "R_UPPER_ARM", "R_FOREARM", "R_HAND", "L_THIGH", "L_SHIN", "L_FOOT", "R_THIGH", "R_SHIN", "R_FOOT"]
PARENT = [-1, 0, 1, 2, 3, 2, 5, 6, 7, 2, 9, 10, 11, 0, 13, 14, 0, 16, 17]
SOURCE = ["Hips", "Spine", "Spine1", "Neck1", "Head", "LeftShoulder", "LeftArm", "LeftForeArm", "LeftHand",
          "RightShoulder", "RightArm", "RightForeArm", "RightHand", "LeftUpLeg", "LeftLeg", "LeftFoot",
          "RightUpLeg", "RightLeg", "RightFoot"]
CHILD = {"LeftArm": "LeftForeArm", "LeftForeArm": "LeftHand", "LeftHand": "LeftHandIndex1", "RightArm": "RightForeArm",
         "RightForeArm": "RightHand", "RightHand": "RightHandIndex1", "LeftUpLeg": "LeftLeg", "LeftLeg": "LeftFoot",
         "RightUpLeg": "RightLeg", "RightLeg": "RightFoot"}

# Tope de cada articulación respecto a su padre, en grados.
LIMIT = {"SPINE": 60, "CHEST": 40, "NECK": 50, "HEAD": 45, "L_SHOULDER": 40, "R_SHOULDER": 40, "L_FOOT": 65, "R_FOOT": 65}

# Postura neutra respecto al padre de lo que no cuelga alineado con él: el pie es perpendicular a la tibia.
NEUTRAL = {"L_FOOT": [0, 0, 1.0, 0], "R_FOOT": [0, 0, 1.0, 0]}
WRIST, PRONATION = 75.0, 110.0
HINGE = {"L_FOREARM": 1, "R_FOREARM": 1, "L_SHIN": -1, "R_SHIN": -1}
MAX_FLEX = 145.0


# ---------------------------------------------------------------- lectura

def fetch(clip, mirror, folder):
    path = os.path.join(folder, clip["id"] + ".bvh")
    if not os.path.exists(path):
        os.makedirs(folder, exist_ok=True)
        with urllib.request.urlopen(url(clip, mirror), timeout=90) as r:
            data = r.read()
        with open(path, "wb") as f:
            f.write(data)
    return path


def url(clip, mirror):
    return "%s/%03d/%s.bvh" % (mirror, int(clip["id"].split("_")[0]), clip["id"])


def parse(path):
    """Jerarquía, desplazamientos en metros, canales y cuadros de un .bvh."""
    names, parents, offsets, channels, stack = [], [], [], [], []
    current = -1
    with open(path) as f:
        head, body = f.read().split("MOTION", 1)
    for line in head.splitlines():
        t = line.split()
        if not t:
            continue
        if t[0] in ("ROOT", "JOINT"):
            names.append(t[1])
            parents.append(stack[-1] if stack else -1)
            offsets.append([0.0] * 3)
            channels.append([])
            current = len(names) - 1
        elif t[0] == "End":
            current = -1
        elif t[0] == "{":
            stack.append(current)
        elif t[0] == "}":
            stack.pop()
        elif t[0] == "OFFSET" and current >= 0:
            offsets[current] = [float(x) for x in t[1:4]]
        elif t[0] == "CHANNELS":
            channels[current] = t[2:]
    lines = [l for l in body.splitlines() if l.strip()]
    step = float(next(l for l in lines if l.startswith("Frame Time")).split(":")[1])
    data = np.array([l.split() for l in lines if not l.startswith("Frame")], dtype=float)
    return names, parents, np.array(offsets) * UNIT, channels, data, step


def turn(axis, degrees):
    a = np.radians(degrees)
    c, s, o, z = np.cos(a), np.sin(a), np.ones_like(a), np.zeros_like(a)
    rows = {"X": [[o, z, z], [z, c, -s], [z, s, c]], "Y": [[c, z, s], [z, o, z], [-s, z, c]], "Z": [[c, -s, z], [s, c, z], [z, z, o]]}
    return np.array(rows[axis]).transpose(2, 0, 1)


def forward(names, parents, offsets, channels, data):
    n = len(data)
    rot, pos, k = [], [], 0
    for i in range(len(names)):
        r = np.tile(np.eye(3), (n, 1, 1))
        p = np.tile(offsets[i], (n, 1))
        for c in channels[i]:
            if c.endswith("position"):
                p[:, "XYZ".index(c[0])] += data[:, k] * UNIT
            else:
                r = r @ turn(c[0], data[:, k])
            k += 1
        up = parents[i]
        if up >= 0:
            p = pos[up] + np.einsum("nij,nj->ni", rot[up], p)
            r = rot[up] @ r
        rot.append(r)
        pos.append(p)
    return np.array(rot), np.array(pos)


# ---------------------------------------------------------------- cálculo

def smooth(x, sigma):
    """Suavizado gaussiano por columnas; [sigma] en cuadros."""
    half = int(3 * sigma)
    k = np.exp(-0.5 * (np.arange(-half, half + 1) / sigma) ** 2)
    k /= k.sum()
    pad = np.pad(x, [(half, half)] + [(0, 0)] * (x.ndim - 1), mode="reflect", reflect_type="odd")
    return np.apply_along_axis(lambda c: np.convolve(c, k, "valid"), 0, pad)


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-9)


def aim(along, front):
    """Marco con +Y en [along] y +Z lo más cerca posible de [front]."""
    y = unit(np.asarray(along, float))
    x = unit(np.cross(y, front))
    return np.stack([x, y, np.cross(x, y)], axis=-1)


def quat(m):
    """Matrices -> cuaterniones xyzw, eligiendo siempre la rama estable."""
    t = np.stack([m[:, 0, 0] - m[:, 1, 1] - m[:, 2, 2], m[:, 1, 1] - m[:, 0, 0] - m[:, 2, 2],
                  m[:, 2, 2] - m[:, 0, 0] - m[:, 1, 1], m[:, 0, 0] + m[:, 1, 1] + m[:, 2, 2]], 1)
    k = t.argmax(1)
    q = np.zeros((len(m), 4))
    for c in range(4):
        i = np.where(k == c)[0]
        if len(i) == 0:
            continue
        w = m[i]
        s = 2 * np.sqrt(np.maximum(1 + t[i, c], 1e-12))
        if c == 3:
            q[i] = np.stack([(w[:, 2, 1] - w[:, 1, 2]) / s, (w[:, 0, 2] - w[:, 2, 0]) / s, (w[:, 1, 0] - w[:, 0, 1]) / s, s / 4], 1)
        else:
            a, b = (c + 1) % 3, (c + 2) % 3
            q[i, c] = s / 4
            q[i, a] = (w[:, a, c] + w[:, c, a]) / s
            q[i, b] = (w[:, b, c] + w[:, c, b]) / s
            q[i, 3] = (w[:, b, a] - w[:, a, b]) / s
    q = unit(q)
    for i in range(1, len(q)):
        if q[i] @ q[i - 1] < 0:
            q[i] = -q[i]
    return q


def slerp(a, b, t):
    d = np.sum(a * b, axis=1, keepdims=True)
    b = np.where(d < 0, -b, b)
    d = np.clip(np.abs(d), 0, 1)
    w = np.arccos(d)
    s = np.sin(w)
    near = s < 1e-5
    s = np.where(near, 1, s)
    t = np.asarray(t, float).reshape(-1, 1)
    return unit(np.where(near, a + (b - a) * t, (np.sin((1 - t) * w) * a + np.sin(t * w) * b) / s))


def about_y(angle):
    return turn("Y", np.degrees(angle))


def clamp_joint(name, q):
    """Tope anatómico: bisagra pura en codos y rodillas, cono en el resto."""
    q = np.where(q[:, 3:] < 0, -q, q)
    if name in HINGE:
        sign = HINGE[name]
        # Torsión alrededor de X (la bisagra) separada del resto.
        twist = np.zeros_like(q)
        twist[:, 0], twist[:, 3] = q[:, 0], q[:, 3]
        twist = unit(twist)
        angle = np.degrees(2 * np.arctan2(twist[:, 0], twist[:, 3])) * sign
        kept = np.radians(np.clip(angle, 0, MAX_FLEX)) * sign / 2
        bend = np.stack([np.sin(kept), kept * 0, kept * 0, np.cos(kept)], 1)
        rest = multiply(q, twist * [-1, -1, -1, 1])
        return multiply(cone(rest, 45.0 if "FOREARM" in name else 25.0), bend), angle
    if "HAND" in name:
        # Pronación (giro sobre el propio antebrazo) y muñeca, cada una con su tope alrededor de la palma hacia abajo.
        palm = np.radians(-45 if name[0] == "L" else 45)
        base = np.tile([0, np.sin(palm), 0, np.cos(palm)], (len(q), 1))
        q = multiply(q, base * [-1, -1, -1, 1])
        q = np.where(q[:, 3:] < 0, -q, q)
        twist = np.zeros_like(q)
        twist[:, 1], twist[:, 3] = q[:, 1], q[:, 3]
        twist = unit(twist)
        bend = cone(multiply(q, twist * [-1, -1, -1, 1]), WRIST)
        return multiply(multiply(bend, cone(twist, PRONATION)), base), opening(q)
    if name in NEUTRAL:
        base = np.tile(NEUTRAL[name], (len(q), 1))
        q = multiply(base * [-1, -1, -1, 1], q)
        return multiply(base, cone(q, LIMIT[name])), opening(q)
    return cone(q, LIMIT[name]) if name in LIMIT else q, opening(q)


def opening(q):
    return np.degrees(2 * np.arccos(np.clip(np.abs(q[:, 3]), 0, 1)))


def cone(q, most):
    q = np.where(q[:, 3:] < 0, -q, q)
    half = np.arccos(np.clip(q[:, 3], -1, 1))
    scale = np.minimum(1, np.radians(most) / 2 / np.maximum(half, 1e-9))
    return slerp(np.tile([0.0, 0, 0, 1], (len(q), 1)), q, scale)


def multiply(a, b):
    ax, ay, az, aw = a.T
    bx, by, bz, bw = b.T
    return np.stack([aw * bx + ax * bw + ay * bz - az * by, aw * by + ay * bw + az * bx - ax * bz,
                     aw * bz + az * bw + ax * by - ay * bx, aw * bw - ax * bx - ay * by - az * bz], 1)


def calm(q, sigma, most):
    """Quita el temblor de los marcadores y, si uno salta de golpe, rehace el tramo a no más de [most] grados por cuadro."""
    q = unit(smooth(q, sigma))
    for _ in range(4):
        step = np.degrees(2 * np.arccos(np.clip(np.sum(q[1:] * q[:-1], 1), -1, 1)))
        fast = np.where(step > most)[0]
        if len(fast) == 0:
            break
        # Tramos rápidos juntos, ensanchados hasta que el giro quepa dentro del tope.
        for run in np.split(fast, np.where(np.diff(fast) > 6)[0] + 1):
            a, b = run[0], run[-1] + 1
            while b - a < len(q) - 1:
                gap = np.degrees(2 * np.arccos(np.clip(abs(q[a] @ q[b]), 0, 1)))
                if gap <= 0.75 * most * (b - a):
                    break
                a, b = max(a - 1, 0), min(b + 1, len(q) - 1)
            t = np.linspace(0, 1, b - a + 1)
            ends = np.tile(q[a], (len(t), 1)), np.tile(q[b], (len(t), 1))
            q[a:b + 1] = slerp(ends[0], ends[1], t)
        for i in np.where(np.sum(q[1:] * q[:-1], 1) < 0)[0]:
            q[i + 1:] *= -1
    return q


def median(flags, half):
    pad = np.pad(flags.astype(float), half, mode="edge")
    return np.convolve(pad, np.ones(2 * half + 1), "valid") > half + 0.5


def retarget(clip, path):
    names, parents, offsets, channels, data, step = parse(path)
    # El primer cuadro de CMU es la pose T de calibración.
    data = data[1:]
    first = int(clip.get("from", 0) / step)
    data = data[first:int(clip["to"] / step) if "to" in clip else None]
    captured = len(data)
    rate = round(1 / step)
    assert captured >= 60, "%s: solo %d cuadros" % (clip["id"], captured)
    rot, pos = forward(names, parents, offsets, channels, data)
    at = names.index
    leg = 0.5 * sum(np.linalg.norm(offsets[at(s + "Leg")]) + np.linalg.norm(offsets[at(s + "Foot")]) for s in ("Left", "Right"))

    # Frente del cuerpo: perpendicular a caderas y hombros, suavizado; el resto del giro queda en la pelvis.
    across = unit(pos[at("LeftUpLeg")] - pos[at("RightUpLeg")]) * 1.5 + unit(pos[at("LeftArm")] - pos[at("RightArm")])
    yaw = np.unwrap(np.arctan2(-across[:, 2], across[:, 0]))
    yaw = smooth(yaw[:, None], 0.10 * rate)[:, 0]
    unyaw = about_y(-yaw)

    # Apoyos: el pie o la puntera quietos y abajo.
    ankles, contacts, lows, flats = [], [], [], []
    for side in ("Left", "Right"):
        a, t = pos[at(side + "Foot")], pos[at(side + "ToeBase")]
        va = np.linalg.norm(np.gradient(smooth(a, 0.012 * rate), step, axis=0), axis=1)
        vt = np.linalg.norm(np.gradient(smooth(t, 0.012 * rate), step, axis=0), axis=1)
        low_a, low_t = np.percentile(a[:, 1], 8), np.percentile(t[:, 1], 8)
        down = (np.minimum(va, vt) < 0.75) & (t[:, 1] < low_t + 0.06) & (a[:, 1] < low_a + 0.13)
        contacts.append(median(down, max(1, int(0.03 * rate))))
        flats.append((va < 0.4) & (vt < 0.4) & (a[:, 1] < low_a + 0.02) & (t[:, 1] < low_t + 0.02))
        ankles.append(a)
        lows.append(low_a)

    world = []
    for bone, source in enumerate(SOURCE):
        r = rot[at(source)]
        if source in CHILD:
            along = offsets[at(CHILD[source])]
            r = r @ aim(along, [0, 1, 0] if "Hand" in source and "Arm" not in source else [0, 0, 1])
        elif source.endswith("Foot"):
            # La suela plana del modelo es la del pie apoyado de la persona, no la de la pose T.
            side = 0 if source.startswith("Left") else 1
            d = np.einsum("nij,j->ni", r, [0, 0, 1.0])
            flat = flats[side] if flats[side].sum() > 5 else contacts[side]
            pitch = np.median(np.arcsin(np.clip(d[flat, 1], -1, 1))) if flat.any() else 0.0
            r = r @ turn("X", np.degrees(np.array([pitch])))[0]
        world.append(unyaw @ r)

    # Camino del cuerpo: el centro de las caderas sin su vaivén.
    hips = 0.5 * (pos[at("LeftUpLeg")] + pos[at("RightUpLeg")])
    path_xz = smooth(hips[:, [0, 2]], 0.16 * rate)
    velocity = np.gradient(path_xz, step, axis=0)
    speed3 = np.einsum("nij,nj->ni", unyaw, np.stack([velocity[:, 0], velocity[:, 0] * 0, velocity[:, 1]], 1))
    centre = np.stack([path_xz[:, 0], np.zeros(captured), path_xz[:, 1]], 1)
    ground = min(lows)

    def place(p):
        q = np.einsum("nij,nj->ni", unyaw, p - centre)
        q[:, 1] -= ground
        return q / leg

    # Mano que bota: la que sube y baja por debajo del hombro con más energía.
    energy = []
    for side in ("Left", "Right"):
        hand, chest = pos[at(side + "Hand")], pos[at("Spine1")]
        v = np.gradient(smooth(hand[:, 1:2] - chest[:, 1:2], 0.01 * rate), step, axis=0)[:, 0]
        level = np.where(hand[:, 1] < chest[:, 1], v * v, 0)
        energy.append(smooth(level[:, None], 0.28 * rate)[:, 0])
    bounce = [(energy[s] > 0.25) & (energy[s] > 1.5 * energy[1 - s]) for s in (0, 1)]

    # Remuestreo a 30 FPS: giros con slerp, posiciones con media de los cuadros vecinos.
    total = int((captured - 1) / rate * FPS) + 1
    when = np.arange(total) * rate / FPS
    i0 = np.minimum(when.astype(int), captured - 1)
    i1 = np.minimum(i0 + 1, captured - 1)
    frac = when - i0

    def sample(x):
        return x[i0] + (x[i1] - x[i0]) * frac[:, None]

    turns, extremes = [], {}
    whole = [quat(w) for w in world]
    for bone, name in enumerate(BONES):
        q = whole[bone]
        if PARENT[bone] >= 0:
            q = multiply(whole[PARENT[bone]] * [-1, -1, -1, 1], q)
        q, angle = clamp_joint(name, q)
        extremes[name] = (float(np.percentile(angle, 1)), float(np.percentile(angle, 99)))
        for i in np.where(np.sum(q[1:] * q[:-1], 1) < 0)[0]:
            q[i + 1:] *= -1
        limit = 50.0 if "HAND" in name else 60.0
        q = calm(q, 0.012 * rate, limit / (rate / FPS))
        turns.append(slerp(q[i0], q[i1], frac))
    soft = 0.008 * rate
    rows = np.concatenate([
        sample(smooth(place(hips), soft)) * 8000, sample(speed3[:, [0, 2]] / leg) * 2000,
        sample(np.gradient(yaw, step)[:, None]) * 1000, sample(smooth(place(ankles[0]), soft)) * 8000, sample(smooth(place(ankles[1]), soft)) * 8000], 1)
    near = np.minimum(np.round(when).astype(int), captured - 1)
    mask = sum(np.where(f[near], bit, 0) for f, bit in zip(contacts + bounce, (1, 2, 4, 8)))

    jump, worst = 0.0, ""
    for name, q in zip(BONES, turns):
        most = float(opening(np.stack([np.sum(q[1:] * q[:-1], 1)] * 4, 1)).max())
        if most > jump:
            jump, worst = most, name
    packed = np.concatenate([pack(q) for q in turns] + [np.clip(np.round(rows), -32767, 32767).astype(np.int16), mask.astype(np.int16)[:, None]], 1)
    assert np.isfinite(rows).all() and all(np.isfinite(q).all() for q in turns), clip["id"]
    blob = b"MCP2" + struct.pack("<HH", total, FPS) + packed.astype("<i2").tobytes()
    slow = np.linalg.norm(speed3, axis=1)
    return blob, {
        "id": clip["id"], "set": clip["set"], "frames": total, "captured": captured, "leg": round(leg, 4), "jump": round(jump, 1), "worst": worst,
        "speed": round(float(np.percentile(slow, 95)), 2), "hips": round(float(np.percentile(place(hips)[:, 1], 5)), 3),
        "hand": [round(float(b.mean()), 2) for b in bounce], "sole": [round(float(c.mean()), 2) for c in contacts], "extremes": extremes,
    }


def pack(q):
    """Los tres componentes menores en 15 bits, con el índice del mayor en el bit bajo de los dos primeros."""
    k = np.abs(q).argmax(1)
    q = q * np.where(q[np.arange(len(q)), k] < 0, -1, 1)[:, None]
    rest = np.array([[i for i in range(4) if i != c] for c in range(4)])[k]
    v = np.take_along_axis(q, rest, 1) * np.sqrt(2)
    code = np.clip(np.round(v * 16383), -16383, 16383).astype(np.int32) * 2
    code[:, 0] |= k & 1
    code[:, 1] |= k >> 1
    return code.astype(np.int16)


# ---------------------------------------------------------------- salida

def work(job):
    clip, mirror, folder = job
    path = fetch(clip, mirror, folder)
    with open(path, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()
    blob, info = retarget(clip, path)
    info["sha256"] = digest
    info["url"] = url(clip, mirror)
    info["title"] = clip["title"]
    with open(os.path.join(OUT, "compiled", clip["id"] + ".mcp"), "wb") as f:
        f.write(blob)
    return info


LICENSE = """MOTION CAPTURE DATA - SOURCES AND LICENSE
=========================================

All clips in compiled/ come from real human motion capture recorded at 120 FPS by the
Carnegie Mellon University Graphics Lab, http://mocap.cs.cmu.edu
BVH conversion by Bruce Hahne (cgspeed.com), mirrored at https://github.com/una-dinosauria/cmu-mocap

Usage rights, as stated by CMU and quoted in the READMEFIRST.txt of the BVH release:

  "Use this data! This data is free for use in research and commercial projects worldwide.
   If you publish results obtained using this data, we would appreciate it if you would send the
   citation to your published paper to jkh+mocap@cs.cmu.edu, and also would add this text to your
   acknowledgments section: The data used in this project was obtained from mocap.cs.cmu.edu.
   The database was created with funding from NSF EIA-0196217."

  "CMU places no restrictions on the use of the original dataset, and I (Bruce) place no
   additional restrictions on the use of this particular BVH conversion."

Acknowledgment: The data used in this project was obtained from mocap.cs.cmu.edu.
The database was created with funding from NSF EIA-0196217.

Changes made here (tools/mocap/mocap_retarget.py): retargeted to the game skeleton, resampled to
30 FPS and packed. No proprietary game assets are used.

Clip     Captured  Compiled  Description / URL / SHA-256 of the source file
"""


def main():
    folder = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "raw")
    with open(os.path.join(HERE, "clips.json")) as f:
        config = json.load(f)
    os.makedirs(os.path.join(OUT, "compiled"), exist_ok=True)
    with Pool(4) as pool:
        infos = pool.map(work, [(c, config["mirror"], folder) for c in config["clips"]], chunksize=1)
    with open(os.path.join(OUT, "compiled", "index.json"), "w") as f:
        json.dump({"clips": [{k: i[k] for k in ("id", "set", "frames", "title")} for i in infos]}, f, separators=(",", ":"))
    with open(os.path.join(OUT, "MOCAP_LICENSE.txt"), "w") as f:
        f.write(LICENSE)
        for i in infos:
            f.write("%-8s %5d f   %4d f    %s\n         %s\n         %s\n" % (i["id"], i["captured"], i["frames"], i["title"], i["url"], i["sha256"]))
    for i in infos:
        print("%-7s %-8s %5d->%4d  v95 %.2f  cadera %.2f  salto %5.1f %-11s mano %s  suela %s" % (
            i["id"], i["set"], i["captured"], i["frames"], i["speed"], i["hips"], i["jump"], i["worst"], i["hand"], i["sole"]))
    if "-v" in sys.argv:
        for name in BONES:
            print("%-12s %6.1f %6.1f" % (name, min(i["extremes"][name][0] for i in infos), max(i["extremes"][name][1] for i in infos)))
    print("%d clips, %d cuadros, %d KB" % (len(infos), sum(i["frames"] for i in infos), sum(i["frames"] for i in infos) * 140 // 1024))


if __name__ == "__main__":
    main()
