#!/usr/bin/env python3
"""Monta los .glb de los jugadores a partir de los packs CC0 de Quaternius.

    python3 bake.py <carpeta assets con universal_base_characters y universal_animation_library(_2)> <salida>

Cuerpo, cara, manos y pelo son los de Universal Base Characters. La camiseta, el pantalón y los calcetines se recortan de
la superficie de ese mismo cuerpo, así heredan sus pesos; las zapatillas se añaden. Los clips son los de Universal Animation
Library 1 y 2, pasados al esqueleto de cada cuerpo. Necesita numpy, scipy, pillow y meshoptimizer.
"""
import ctypes as C
import io, json, struct, sys
import numpy as np
from PIL import Image
from scipy.sparse import coo_matrix
from scipy.sparse.csgraph import connected_components
from scipy.spatial import cKDTree
import meshoptimizer as mo

HEIGHT = 1.94
FPS = 30
KIT = 512
CLIPS = {
    'universal_animation_library/UAL1.glb': ['Idle_Loop', 'Walk_Loop', 'Jog_Fwd_Loop', 'Sprint_Loop', 'Jump_Start', 'Jump_Loop', 'Jump_Land',
                                            'Crouch_Idle_Loop', 'Crouch_Fwd_Loop', 'Dance_Loop', 'Hit_Chest'],
    'universal_animation_library_2/UAL2.glb': ['Yes', 'Idle_No_Loop', 'Chest_Open'],
}
CORE = ['root', 'pelvis', 'spine_01', 'spine_02', 'spine_03', 'neck_01', 'Head'] + \
    [b + s for s in ('_l', '_r') for b in ('clavicle', 'upperarm', 'lowerarm', 'hand', 'thumb_01', 'thumb_02', 'index_01', 'index_02',
                                          'middle_01', 'middle_02', 'ring_01', 'ring_02', 'pinky_01', 'pinky_02', 'thigh', 'calf', 'foot', 'ball')]
CT = {5120: np.int8, 5121: np.uint8, 5122: np.int16, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}
NC = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT4': 16}


# ------------------------------------------------------------------ lectura

class Gltf:
    def __init__(self, path):
        raw = open(path, 'rb').read()
        if raw[:4] == b'glTF':
            n = struct.unpack('<I', raw[12:16])[0]
            self.j, self.b = json.loads(raw[20:20 + n]), raw[28 + n:]
        else:
            self.j = json.loads(raw)
            self.b = open(path.rsplit('/', 1)[0] + '/' + self.j['buffers'][0]['uri'], 'rb').read()
        nodes = self.j['nodes']
        self.parent = {c: i for i, n in enumerate(nodes) for c in n.get('children', [])}
        self.index = {n.get('name'): i for i, n in enumerate(nodes)}

    def read(self, i):
        a = self.j['accessors'][i]
        v = self.j['bufferViews'][a['bufferView']]
        t, c = np.dtype(CT[a['componentType']]), NC[a['type']]
        at = v.get('byteOffset', 0) + a.get('byteOffset', 0)
        step = v.get('byteStride', t.itemsize * c)
        d = np.frombuffer(self.b, np.uint8, count=step * (a['count'] - 1) + t.itemsize * c, offset=at)
        rows = np.lib.stride_tricks.as_strided(d, (a['count'], t.itemsize * c), (step, 1))
        out = np.frombuffer(rows.tobytes(), t).reshape(a['count'], c).astype(np.float64)
        if a.get('normalized'):
            out = out / np.iinfo(t).max
        return out

    def local(self, i):
        n = self.j['nodes'][i]
        return np.array(n.get('translation', [0, 0, 0]), float), np.array(n.get('rotation', [0, 0, 0, 1]), float)

    def worlds(self, trs=None):
        done = {}

        def go(i):
            if i not in done:
                t, q = trs[i] if trs and i in trs else self.local(i)
                if i in self.parent:
                    pt, pq = go(self.parent[i])
                    t, q = pt + rot(pq, t), mul(pq, q)
                done[i] = (t, q)
            return done[i]
        for i in range(len(self.j['nodes'])):
            go(i)
        return done


def mul(a, b):
    ax, ay, az, aw = np.moveaxis(np.asarray(a), -1, 0)
    bx, by, bz, bw = np.moveaxis(np.asarray(b), -1, 0)
    return np.stack([aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx,
                     aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz], -1)


def conj(q):
    return np.asarray(q) * np.array([-1, -1, -1, 1])


def rot(q, v):
    q, v = np.asarray(q), np.asarray(v)
    u = q[..., :3]
    t = 2 * np.cross(u, v)
    return v + q[..., 3:4] * t + np.cross(u, t)


def matrix(t, q):
    x, y, z, w = q
    m = np.eye(4)
    m[:3, :3] = [[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                 [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                 [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]]
    m[:3, 3] = t
    return m


def smooth(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


# ------------------------------------------------------------------ mallas

def simplify(dst, index, p, attrs, target, error, options):
    """meshopt_simplifyWithAttributes: la envoltura de Python declara mal sus tipos."""
    from meshoptimizer._loader import lib
    f, u, z = C.POINTER(C.c_float), C.POINTER(C.c_uint), C.c_size_t
    call = C.CFUNCTYPE(z, u, u, z, f, z, z, f, z, f, z, C.c_void_p, z, C.c_float, C.c_uint, f)(('meshopt_simplifyWithAttributes', lib))
    weights = np.ones(attrs.shape[1], np.float32)
    return call(dst.ctypes.data_as(u), index.ctypes.data_as(u), index.size, p.ctypes.data_as(f), len(p), 12, attrs.ctypes.data_as(f),
                4 * attrs.shape[1], weights.ctypes.data_as(f), attrs.shape[1], None, target, error, options, C.byref(C.c_float()))


class Mesh:
    """Vértices con posición, normal, UV y pesos densos sobre CORE."""

    def __init__(self, p, n, u, w, f):
        self.p, self.n, self.u, self.w, self.f = p, n, u, w, f.astype(np.int64)

    def clip(self, field):
        """La parte con [field] > 0, cortada limpiamente por la línea cero."""
        d = field(self.p)
        p, n, u, w = [list(x) for x in (self.p, self.n, self.u, self.w)]
        cut, out = {}, []

        def edge(a, b):
            k = (min(a, b), max(a, b))
            if k not in cut:
                t = d[k[0]] / (d[k[0]] - d[k[1]])
                for s in (p, n, u, w):
                    s.append(s[k[0]] * (1 - t) + s[k[1]] * t)
                cut[k] = len(p) - 1
            return cut[k]
        for tri in self.f:
            inside = [d[i] > 0 for i in tri]
            if all(inside):
                out.append(tuple(tri))
            elif any(inside):
                poly = []
                for i in range(3):
                    a, b = tri[i], tri[(i + 1) % 3]
                    if inside[i]:
                        poly.append(a)
                    if inside[i] != inside[(i + 1) % 3]:
                        poly.append(edge(a, b))
                out += [(poly[0], poly[i], poly[i + 1]) for i in range(1, len(poly) - 1)]
        return Mesh(np.array(p), np.array(n), np.array(u), np.array(w), np.array(out).reshape(-1, 3)).compact()

    def compact(self):
        used, inv = np.unique(self.f.ravel(), return_inverse=True)
        return Mesh(self.p[used], self.n[used], self.u[used], self.w[used], inv.reshape(-1, 3))

    def welded(self):
        """Funde los vértices que comparten posición: para prendas, que llevan UV nuevas."""
        near = cKDTree(self.p).query_pairs(8e-4, output_type='ndarray')
        links = coo_matrix((np.ones(len(near)), (near[:, 0], near[:, 1])), shape=(len(self.p),) * 2)
        _, group = connected_components(links, directed=False)
        _, first, inv = np.unique(group, return_index=True, return_inverse=True)
        f = inv.ravel()[self.f]
        f = f[(f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 0] != f[:, 2])]
        m = Mesh(self.p[first], self.n[first], self.u[first], self.w[first], f).compact()
        return m.shade()

    def largest(self):
        """Solo la pieza conexa más grande."""
        e = np.concatenate([self.f[:, [0, 1]], self.f[:, [1, 2]]])
        _, group = connected_components(coo_matrix((np.ones(len(e)), (e[:, 0], e[:, 1])), shape=(len(self.p),) * 2), directed=False)
        best = np.bincount(group[self.f[:, 0]]).argmax()
        return Mesh(self.p, self.n, self.u, self.w, self.f[group[self.f[:, 0]] == best]).compact()

    def shade(self):
        a, b, c = (self.p[self.f[:, i]] for i in range(3))
        g = np.cross(b - a, c - a)
        n = np.zeros_like(self.p)
        for i in range(3):
            np.add.at(n, self.f[:, i], g)
        self.n = n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
        return self

    def relax(self, rounds, strength=0.5, keep=None):
        """Alisado laplaciano; el borde abierto solo se alisa a lo largo de sí mismo."""
        e = np.concatenate([self.f[:, [0, 1]], self.f[:, [1, 2]], self.f[:, [2, 0]]])
        key = np.sort(e, axis=1)
        uniq, count = np.unique(key, axis=0, return_counts=True)
        rim = uniq[count == 1]
        border = np.zeros(len(self.p), bool)
        border[rim.ravel()] = True
        both = np.concatenate([uniq, uniq[:, ::-1]])
        both = both[~border[both[:, 0]]]
        both = np.concatenate([both, rim, rim[:, ::-1]])
        for _ in range(rounds):
            s, c = np.zeros_like(self.p), np.zeros(len(self.p))
            np.add.at(s, both[:, 0], self.p[both[:, 1]])
            np.add.at(c, both[:, 0], 1)
            k = strength * (c > 0)[:, None]
            self.p = self.p * (1 - k) + s / np.maximum(c, 1)[:, None] * k
        return self.shade()

    def reduce(self, triangles, error=0.02, uv=0.35, lock=True):
        if len(self.f) <= triangles:
            return self
        attrs = np.concatenate([self.n * 0.35, self.u * uv * 8], 1).astype(np.float32)
        dst = np.zeros(self.f.size, np.uint32)
        n = simplify(dst, self.f.ravel().astype(np.uint32), self.p.astype(np.float32), attrs, triangles * 3, error, 1 if lock else 0)
        return Mesh(self.p, self.n, self.u, self.w, dst[:n].reshape(-1, 3)).compact()

    def __add__(self, o):
        return Mesh(*(np.concatenate(x) for x in ((self.p, o.p), (self.n, o.n), (self.u, o.u), (self.w, o.w))),
                    np.concatenate([self.f, o.f + len(self.p)]))


def cell(col, row=0):
    """Centro de una muestra de color de la equipación."""
    return np.array([(col + 0.5) * 32 / KIT, (448 + row * 32 + 16) / KIT])


SHOE, SOLE, SOCK, TRIM, BAND, LACE = range(6)


def solid(m, col):
    m.u = np.tile(cell(col), (len(m.p), 1))
    return m


# ------------------------------------------------------------------ personaje

class Character:
    def __init__(self, assets, name):
        self.src = Gltf(f'{assets}/universal_base_characters/Base Characters/Superhero_{name}_FullBody.gltf')
        self.female = name == 'Female'
        W = self.src.worlds()
        body = self.src.j['meshes'][2]['primitives'][0]
        top = self.src.read(body['attributes']['POSITION'])[:, 1].max()
        self.k = HEIGHT / (top + 0.012)
        self.rest = {b: (W[self.src.index[b]][0] * self.k, W[self.src.index[b]][1]) for b in CORE}
        self.up = {b: self.ancestor(b) for b in CORE}
        self.body, self.brows, self.eyes = self.mesh(self.src, 2), self.mesh(self.src, 0), self.mesh(self.src, 1)
        self.at = lambda b: self.rest[b][0]

    def ancestor(self, b):
        i = self.src.index[b]
        while i in self.src.parent:
            i = self.src.parent[i]
            n = self.src.j['nodes'][i].get('name')
            if n in CORE:
                return n
        return None

    def mesh(self, g, i):
        pr = g.j['meshes'][i]['primitives'][0]
        a = pr['attributes']
        joints = [g.j['nodes'][k]['name'] for k in g.j['skins'][0]['joints']]
        col = []
        for name in joints:
            k = g.index[name]
            while g.j['nodes'][k].get('name') not in CORE:
                k = g.parent[k]
            col.append(CORE.index(g.j['nodes'][k]['name']))
        col = np.array(col)
        J, Q = g.read(a['JOINTS_0']).astype(int), g.read(a['WEIGHTS_0'])
        w = np.zeros((len(J), len(CORE)))
        for c in range(4):
            np.add.at(w, (np.arange(len(J)), col[J[:, c]]), Q[:, c])
        w /= w.sum(1, keepdims=True)
        return Mesh(g.read(a['POSITION']) * self.k, g.read(a['NORMAL']), g.read(a['TEXCOORD_0']), w, g.read(pr['indices']).reshape(-1, 3))

    def hair(self, assets, name, triangles):
        g = Gltf(f'{assets}/universal_base_characters/Hairstyles/Rigged/{name}.gltf')
        # Los cascos vienen a la escala y altura del cuerpo de su pack.
        m = self.mesh(g, 0)
        if 'Buzzed' in name:
            m.p = m.p + m.n * 0.004
        return m.reduce(triangles, 0.05, 0.02, lock=False)

    # -------------------------------------------------------------- prendas

    def fields(self):
        sh, neck, hip, knee = self.at('upperarm_l'), self.at('neck_01'), self.at('thigh_l'), self.at('calf_l')
        sx, sy = sh[0], sh[1]
        f = self.female
        waist = hip[1] + 0.045
        hem = knee[1] + (0.055 if not f else 0.085)

        def jersey(p, grow=0.0, arm=0.0):
            x, y, z = np.abs(p[:, 0]), p[:, 1], p[:, 2]
            hole = (sx - (0.026 if not f else 0.018)) + 2.0 * np.maximum(sy - 0.080 - y, 0)
            front = smooth(-0.06, 0.05, z)
            r = 0.080 + 0.014 * front
            cy = neck[1] + 0.034 - 0.012 * front
            scoop = np.sqrt(x * x + ((y - cy) * (0.95 - 0.12 * front)) ** 2) - r
            scoop = np.where(y > cy, np.minimum(scoop, x - r), scoop)
            return np.minimum(np.minimum(hole - x - arm, scoop), y - (hip[1] - 0.052)) - grow

        def shorts(p, grow=0.0):
            return np.minimum(waist - p[:, 1], p[:, 1] - hem) - grow
        return jersey, shorts, waist, hem

    def dress(self):
        jersey, shorts, waist, hem = self.fields()
        hip, knee, foot = self.at('thigh_l'), self.at('calf_l'), self.at('foot_l')
        W = lambda n: CORE.index(n)

        # Camiseta de tirantes, algo suelta y más ancha abajo.
        j = self.body.clip(jersey).welded().largest().relax(9)
        low = smooth(self.at('spine_03')[1], hip[1] - 0.05, j.p[:, 1])
        low = 1 - smooth(hip[1] - 0.05, self.at('spine_03')[1], j.p[:, 1])
        j.p = j.p + j.n * (0.013 + 0.006 * low)[:, None]
        j.p[:, 0] *= 1 + (0.10 if not self.female else 0.05) * low
        j.p[:, 2] = j.p[:, 2] + np.sign(j.p[:, 2] + 0.03) * 0.010 * low
        # La falda de la camiseta sigue al tronco, no a los muslos.
        self.shift(j, ['thigh_l', 'thigh_r'], 'pelvis')
        # Y las sisas al pecho: al bajar el brazo la tela no se arruga dentro de la axila.
        for side in 'lr':
            self.shift(j, ['upperarm_' + side, 'lowerarm_' + side], 'spine_03')
        j = j.shade().reduce(760, 0.02, 0)
        j = self.project(j, 0.0, 0.5, 0.0, 0.5, 0.31, hip[1] - 0.07, self.at('neck_01')[1] + 0.05)

        # Pantalón por encima de la rodilla, con vuelo.
        s = self.body.clip(shorts).welded().relax(6)
        t = np.clip((waist - s.p[:, 1]) / (waist - hem), 0, 1)
        side = np.where(s.p[:, 0] >= 0, 1, -1)
        axis = np.stack([side * hip[0], s.p[:, 1], np.full(len(t), hip[2] + 0.005)], 1)
        out = s.p - axis
        leg = smooth(0.18, 0.55, t)[:, None]
        s.p = s.p + s.n * 0.012 + out * leg * (0.30 if not self.female else 0.34)
        s.p[:, 0] = side * np.maximum(np.abs(s.p[:, 0]), 0.004 * leg[:, 0])
        self.shift(s, ['calf_l'], 'thigh_l')
        self.shift(s, ['calf_r'], 'thigh_r')
        s = s.shade().reduce(620, 0.02, 0)
        s = self.project(s, 0.0, 0.375, 0.5, 0.875, 0.30, hem - 0.02, waist + 0.02)

        kit = j + s
        # Calcetines y muñequera.
        top, low = foot[1] + 0.165, foot[1] - 0.03
        for x in (1, -1):
            c = self.body.clip(lambda p: np.minimum(np.minimum(top - p[:, 1], p[:, 1] - low), p[:, 0] * x)).welded().relax(2)
            c.p += c.n * 0.0055
            kit = kit + solid(c.reduce(110, 0.03, 0), SOCK)
            kit = kit + self.sneaker(x)
        hand, elbow = self.at('hand_l'), self.at('lowerarm_l')
        c = self.body.clip(lambda p: np.minimum(hand[0] - 0.018 - p[:, 0], p[:, 0] - hand[0] + 0.072)).welded().relax(2)
        c.p += c.n * 0.006
        kit = kit + solid(c.reduce(60, 0.03, 0), BAND)

        # Ojos: su recorte de textura va dentro de la equipación.
        e = self.eyes.reduce(170, 0.05, 0.3, lock=False)
        e.u = np.array([0.75, 0.5]) + np.clip(e.u, 0, 1) * 0.25
        kit = kit + e

        # Piel visible: lo cubierto se quita con un margen bajo cada dobladillo.
        skin = self.body.clip(lambda p: -np.maximum(np.maximum(jersey(p, 0.022, -0.006), shorts(p, 0.035)),
                                                   np.minimum(waist + 0.12 - p[:, 1], p[:, 1] - waist + 0.12)))
        # La piel que asoma bajo la sisa se mueve con el pecho, igual que la tela que la tapa.
        near = smooth(-0.045, -0.005, jersey(skin.p))
        for side in 'lr':
            for bone in ('upperarm_', 'lowerarm_'):
                moved = skin.w[:, CORE.index(bone + side)] * near
                skin.w[:, CORE.index(bone + side)] -= moved
                skin.w[:, CORE.index('spine_03')] += moved
        skin = skin.clip(lambda p: p[:, 1] - (top - 0.02))
        head = skin.clip(lambda p: p[:, 1] - self.at('neck_01')[1] - 0.02)
        rest = skin.clip(lambda p: self.at('neck_01')[1] + 0.02 - p[:, 1])
        hands = rest.clip(lambda p: np.abs(p[:, 0]) - hand[0] + 0.01)
        limbs = rest.clip(lambda p: hand[0] - 0.01 - np.abs(p[:, 0]))
        skin = head.reduce(1150, 0.02) + hands.reduce(900, 0.03) + limbs.reduce(900, 0.02)

        # Cinta de la frente.
        brow = self.brows.p[:, 1].max()
        band = self.body.clip(lambda p: np.minimum(brow + 0.052 + 0.10 * p[:, 2] - p[:, 1], p[:, 1] - brow - 0.014 - 0.10 * p[:, 2])).welded().largest().relax(3)
        band.p += band.n * 0.013
        band = solid(band.reduce(150, 0.03, 0), BAND)
        shadow = self.outline(j, s)
        return skin, kit, band, shadow

    def shift(self, m, frm, to):
        for b in frm:
            m.w[:, CORE.index(to)] += m.w[:, CORE.index(b)]
            m.w[:, CORE.index(b)] = 0

    def project(self, m, u0, u1, v0, v1, half, y0, y1):
        """UV planas: el frente en la mitad izquierda del recuadro y la espalda en la derecha."""
        z = -0.03
        m.f = m.f
        front, back = m.clip(lambda p: p[:, 2] - z), m.clip(lambda p: z - p[:, 2])
        for part, at, flip in ((front, u0, 1), (back, u1, -1)):
            u = np.clip(flip * part.p[:, 0] / (2 * half) + 0.5, 0.004, 0.996)
            part.u = np.stack([at + u * (u1 - u0), v0 + np.clip((y1 - part.p[:, 1]) / (y1 - y0), 0.004, 0.996) * (v1 - v0)], 1)
        return front + back

    def sneaker(self, side):
        """Zapatilla lisa: cuerpo y suela por secciones del talón a la puntera."""
        ankle, ball = self.at('foot_l'), self.at('ball_l')
        x0 = ankle[0]
        heel, toe = ankle[2] - 0.070, ball[2] + 0.088
        w = 0.92 if self.female else 1.0
        rows = np.array([[0.00, 0.020, 0.070], [0.05, 0.034, 0.098], [0.16, 0.041, 0.122], [0.30, 0.043, 0.124], [0.44, 0.044, 0.098],
                         [0.60, 0.050, 0.078], [0.78, 0.051, 0.064], [0.90, 0.042, 0.054], [0.97, 0.026, 0.045], [1.00, 0.012, 0.036]])
        mesh = None
        for lo, hi, grow, col in ((0.022, None, 1.0, SHOE), (0.0, 0.030, 1.07, SOLE)):
            pts, ring = [], 10
            for t, r, h in rows:
                z = heel + (toe - heel) * ((t - 0.5) * (1.03 if hi else 1) + 0.5)
                top = hi if hi else h
                cx = x0 + 0.010 * smooth(0.35, 0.8, t)
                for i in range(ring):
                    a = 2 * np.pi * i / ring
                    c, s_ = np.cos(a), np.sin(a)
                    e = 0.45 if hi else 0.75
                    px = np.sign(c) * abs(c) ** e * r * w * grow
                    q = (np.sign(s_) * abs(s_) ** e + 1) / 2
                    if not hi:
                        px *= 1 - 0.28 * q ** 2
                    pts.append((side * (cx + px), lo + (top - lo) * q, z))
            f = []
            n = len(rows)
            for a in range(n - 1):
                for i in range(ring):
                    k = (i + 1) % ring
                    A, B, C, D = a * ring + i, a * ring + k, (a + 1) * ring + k, (a + 1) * ring + i
                    f += [(A, B, C), (A, C, D)]
            for a, flip in ((0, False), (n - 1, True)):
                for i in range(1, ring - 1):
                    tri = (a * ring, a * ring + i + 1, a * ring + i)
                    f.append(tri[::-1] if flip else tri)
            p = np.array(pts)
            weights = np.zeros((len(p), len(CORE)))
            s_ = '_l' if side > 0 else '_r'
            t = smooth(ball[2] - 0.035, ball[2] + 0.035, p[:, 2])
            weights[:, CORE.index('ball' + s_)] = t
            weights[:, CORE.index('foot' + s_)] = 1 - t
            m = Mesh(p, np.zeros_like(p), np.zeros((len(p), 2)), weights, np.array(f)).shade()
            # Orientación hacia fuera.
            if np.einsum('ij,ij->i', m.n, p - p.mean(0)).sum() < 0:
                m.f = m.f[:, ::-1]
                m.shade()
            m = solid(m, col)
            mesh = m if mesh is None else mesh + m
        return mesh

    def outline(self, jersey, shorts):
        """Silueta ligera para el mapa de sombras."""
        parts = [self.body.welded().reduce(700, 0.2, 0, lock=False)]
        for m in (jersey, shorts):
            parts.append(m.welded().reduce(120, 0.2, 0, lock=False))
        parts.append((self.sneaker(1) + self.sneaker(-1)).welded().reduce(80, 0.2, 0, lock=False))
        out = parts[0]
        for p in parts[1:]:
            out = out + p
        out.u[:] = 0
        return out

    # -------------------------------------------------------------- animación

    def clip(self, lib, W0, name):
        """Rotaciones de mundo de la biblioteca llevadas a este cuerpo; la pelvis se escala con la pierna."""
        an = next(a for a in lib.j['animations'] if a['name'] == name)
        tracks = {}
        end = 0
        for c in an['channels']:
            s = an['samplers'][c['sampler']]
            t, v = lib.read(s['input'])[:, 0], lib.read(s['output'])
            if s.get('interpolation') == 'CUBICSPLINE':
                v = v[1::3]
            tracks[(c['target']['node'], c['target']['path'])] = (t, v)
            end = max(end, t[-1])
        times = np.linspace(0, end, max(int(round(end * FPS)), 1) + 1)

        def sample(i, path, fallback):
            if (i, path) not in tracks:
                return np.tile(fallback, (len(times), 1))
            t, v = tracks[(i, path)]
            if path == 'rotation':
                v = v.copy()
                for k in range(1, len(v)):
                    if v[k] @ v[k - 1] < 0:
                        v[k] = -v[k]
            o = np.stack([np.interp(times, t, v[:, c]) for c in range(v.shape[1])], 1)
            return o / np.linalg.norm(o, axis=1, keepdims=True) if path == 'rotation' else o
        trs = {}
        for i, n in enumerate(lib.j['nodes']):
            t, q = lib.local(i)
            trs[i] = (sample(i, 'translation', t), sample(i, 'rotation', q))
        W = lib.worlds(trs)
        world, rots = {}, {}
        for b in CORE:
            i = lib.index[b]
            world[b] = mul(mul(W[i][1], conj(W0[i][1])), np.tile(self.rest[b][1], (len(times), 1)))
        for b in CORE:
            q = mul(conj(world[self.up[b]]), world[b]) if self.up[b] else world[b]
            for k in range(1, len(q)):
                if q[k] @ q[k - 1] < 0:
                    q[k] = -q[k]
            rots[b] = q / np.linalg.norm(q, axis=1, keepdims=True)
        i = lib.index['pelvis']
        ratio = self.at('thigh_l')[1] / W0[lib.index['thigh_l']][0][1]
        pelvis = self.at('pelvis') + (W[i][0] - W0[i][0]) * ratio
        root = self.rest['root']
        pelvis = rot(conj(world['root']), pelvis - root[0])
        return times, rots, pelvis


# ------------------------------------------------------------------ escritura

class Writer:
    def __init__(self):
        self.b, self.views, self.acc = bytearray(), [], []

    def view(self, data, target=None):
        while len(self.b) % 4:
            self.b.append(0)
        self.views.append({'buffer': 0, 'byteOffset': len(self.b), 'byteLength': len(data), **({'target': target} if target else {})})
        self.b += data
        return len(self.views) - 1

    def add(self, a, kind, target=None, bounds=False):
        t = {np.dtype(np.float32): 5126, np.dtype(np.uint16): 5123, np.dtype(np.uint8): 5121}[a.dtype]
        d = {'bufferView': self.view(a.tobytes(), target), 'componentType': t, 'count': len(a), 'type': kind}
        if bounds:
            x = a.reshape(len(a), -1)
            d['min'], d['max'] = x.min(0).tolist(), x.max(0).tolist()
        self.acc.append(d)
        return len(self.acc) - 1


def png(img):
    b = io.BytesIO()
    img.save(b, 'PNG', optimize=True)
    return b.getvalue()


def jpg(img, q=90):
    b = io.BytesIO()
    img.convert('RGB').save(b, 'JPEG', quality=q, subsampling=0)
    return b.getvalue()


def skin_image(path):
    """Piel con el tono neutro: el color de cada jugador lo pone baseColorFactor."""
    a = np.asarray(Image.open(path).convert('RGB').resize((512, 512), Image.LANCZOS), float) / 255
    lin = a ** 2.2
    base = np.median(lin[180:200, 60:110].reshape(-1, 3), 0)
    base = np.array([0.45, 0.225, 0.11]) if base.min() < 0.02 else base
    out = np.clip(lin / base * 0.80, 0, 1)
    return Image.fromarray((np.clip(out, 0, 1) ** (1 / 2.2) * 255).astype(np.uint8)), base


def kit_image(ch, eye):
    """Rojo: luz de la tela. Verde: ribetes de cuello, sisas y bajos. Azul: franja lateral. La celda del ojo es color normal."""
    jersey, shorts, waist, hem = ch.fields()
    hip, neck = ch.at('thigh_l'), ch.at('neck_01')
    a = np.full((KIT, KIT, 3), 255.0)
    a[..., 1:] = 0
    v, u = np.mgrid[0:KIT, 0:KIT] / KIT + 0.5 / KIT

    def noise(x, y, k):
        return np.sin(x * 3.1 * k + 1.7 * np.sin(y * 2.3 * k)) * np.sin(y * 1.9 * k + 2.1 * np.sin(x * 1.3 * k))
    for u0, u1, v0, v1, half, y0, y1, field, top in ((0, 0.5, 0, 0.5, 0.31, hip[1] - 0.07, neck[1] + 0.05, jersey, True),
                                                    (0, 0.375, 0.5, 0.875, 0.30, hem - 0.02, waist + 0.02, shorts, False)):
        for k in range(2):
            lo = u0 + k * (u1 - u0)
            box = (u >= lo) & (u < lo + u1 - u0) & (v >= v0) & (v < v1)
            x = ((u[box] - lo) / (u1 - u0) - 0.5) * 2 * half
            y = y1 - (v[box] - v0) / (v1 - v0) * (y1 - y0)
            d = field(np.stack([x, y, np.full(len(x), 0.10 if k == 0 else -0.12)], 1))
            # Pliegues: verticales y anchos abajo, en abanico hacia las sisas.
            low = 1 - smooth(y0, y1, y)
            fold = 0.050 * np.sin(x * 46 + 2.2 * np.sin(y * 11 + k)) * (0.35 + 0.65 * low) + 0.030 * noise(x * 7, y * 5, 1.0 + 0.3 * k)
            a[box, 0] = 255 * np.clip(0.945 + fold - 0.10 * smooth(0.11, 0.23, np.abs(x)) * (1 if top else 0.4), 0, 1)
            a[box, 1] = 255 * (1 - smooth(0.014, 0.018, d if top else np.where(y < waist - 0.1, y - hem, 1.0)))
            edge = np.abs(x) - (0.128 if top else 0.165) - (0.05 * (1 - low) if top else 0.03 * low)
            a[box, 2] = 255 * smooth(-0.003, 0.003, edge)
    img = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    img.paste(Image.open(eye).convert('RGB').resize((128, 128), Image.LANCZOS), (384, 256))
    return img


def write(ch, assets, out, hairs):
    skin, kit, band, shadow = ch.dress()
    base = f'{assets}/universal_base_characters/Base Characters/'
    w = Writer()
    textures = [skin_image(base + ('T_Superhero_Female_Dark_BaseColor.png' if ch.female else 'T_Superhero_Male_Dark.png'))[0]]
    strands = Image.open(base + ('T_Hair_2_BaseColor.png' if ch.female else 'T_Hair_1_BaseColor.png')).convert('L').resize((256, 256), Image.LANCZOS)
    g = np.asarray(strands, float)
    g = np.clip((g - g.mean()) * 1.25 + 205, 110, 255)
    data = [jpg(textures[0]), png(kit_image(ch, base + 'T_Eye_Brown.png')), jpg(Image.fromarray(g.astype(np.uint8)))]
    images = [{'name': n, 'mimeType': m, 'bufferView': w.view(d)} for n, m, d in zip(('skin', 'kit', 'hair'), ('image/jpeg', 'image/png', 'image/jpeg'), data)]

    def material(name, i, rough, double=False):
        m = {'name': name, 'pbrMetallicRoughness': {'baseColorFactor': [1, 1, 1, 1], 'baseColorTexture': {'index': i}, 'metallicFactor': 0, 'roughnessFactor': rough}}
        return {**m, 'doubleSided': True} if double else m
    materials = [material('Skin', 0, 0.62), material('Kit', 1, 0.82, True), material('Hair', 2, 0.72, True)]
    nodes, meshes = [], []
    for b in CORE:
        t, q = ch.rest[b]
        if ch.up[b]:
            pt, pq = ch.rest[ch.up[b]]
            t, q = rot(conj(pq), t - pt), mul(conj(pq), q)
        nodes.append({'name': b, 'translation': [round(float(x), 6) for x in t], 'rotation': [round(float(x), 7) for x in q / np.linalg.norm(q)],
                      'children': [CORE.index(c) for c in CORE if ch.up[c] == b] or None})
    for n in nodes:
        if n['children'] is None:
            del n['children']
    ibm = np.stack([np.linalg.inv(matrix(*ch.rest[b])).T for b in CORE]).astype(np.float32).reshape(-1, 16)
    skinned = {'joints': list(range(len(CORE))), 'skeleton': 0, 'inverseBindMatrices': w.add(ibm, 'MAT4')}
    info = []

    def part(name, m, mat):
        m = m.compact()
        top = np.argsort(-m.w, axis=1)[:, :4]
        val = np.take_along_axis(m.w, top, 1)
        val[val < 0.02] = 0
        val /= val.sum(1, keepdims=True)
        n = m.n / np.maximum(np.linalg.norm(m.n, axis=1, keepdims=True), 1e-9)
        order = mo.optimize_vertex_cache
        idx = np.zeros(m.f.size, np.uint32)
        order(idx, m.f.ravel().astype(np.uint32), vertex_count=len(m.p))
        top[val == 0] = 0
        pr = {'attributes': {'POSITION': w.add(m.p.astype(np.float32), 'VEC3', 34962, True), 'NORMAL': w.add(n.astype(np.float32), 'VEC3', 34962),
                             'TEXCOORD_0': w.add(m.u.astype(np.float32), 'VEC2', 34962), 'JOINTS_0': w.add(top.astype(np.uint8), 'VEC4', 34962),
                             'WEIGHTS_0': w.add(val.astype(np.float32), 'VEC4', 34962)},
              'indices': w.add(idx.astype(np.uint16), 'SCALAR', 34963), 'material': mat, 'mode': 4}
        meshes.append({'name': name, 'primitives': [pr]})
        nodes.append({'name': name, 'mesh': len(meshes) - 1, 'skin': 0})
        info.append((name, len(m.f), len(m.p)))
    part('Body', skin, 0)
    part('Outfit', kit, 1)
    part('Headband', band, 1)
    brows = ch.brows.reduce(190, 0.05, 0.02, lock=False)
    for h, tris, extra in hairs:
        m = ch.hair(assets, h, tris) + brows
        if extra:
            m = m + ch.hair(assets, extra, 420)
        part(h if not extra else h + '_' + extra.split('_')[1], m, 2)
    part('Shadow', shadow, 0)
    animations = []
    for path, names in CLIPS.items():
        lib = Gltf(f'{assets}/{path}')
        W0 = lib.worlds()
        for name in names:
            times, rots, pelvis = ch.clip(lib, W0, name)
            t_all = w.add(times.astype(np.float32), 'SCALAR', bounds=True)
            t_two = w.add(times[[0, -1]].astype(np.float32), 'SCALAR', bounds=True)
            samplers, channels = [], []

            def track(node, kind, v, still):
                flat = np.abs(v - v[0]).max() < still
                samplers.append({'input': t_two if flat else t_all, 'output': w.add((v[[0, -1]] if flat else v).astype(np.float32), 'VEC4' if kind == 'rotation' else 'VEC3'),
                                 'interpolation': 'LINEAR'})
                channels.append({'sampler': len(samplers) - 1, 'target': {'node': CORE.index(node), 'path': kind}})
            track('pelvis', 'translation', pelvis, 1e-4)
            for b in CORE:
                track(b, 'rotation', rots[b], 2e-3)
            animations.append({'name': name, 'samplers': samplers, 'channels': channels})
    j = {'asset': {'version': '2.0', 'generator': 'Street Hoops 3v3 bake.py', 'copyright': 'CC0 1.0 - Quaternius (quaternius.com)'}, 'scene': 0,
         'scenes': [{'nodes': [0] + [i for i, n in enumerate(nodes) if 'mesh' in n]}], 'nodes': nodes, 'meshes': meshes, 'materials': materials,
         'skins': [skinned], 'animations': animations, 'textures': [{'source': i, 'sampler': 0} for i in range(3)], 'images': images,
         'samplers': [{'magFilter': 9729, 'minFilter': 9987, 'wrapS': 33071, 'wrapT': 33071}], 'accessors': w.acc, 'bufferViews': w.views}
    while len(w.b) % 4:
        w.b.append(0)
    j['buffers'] = [{'byteLength': len(w.b)}]
    text = json.dumps(j, separators=(',', ':')).encode()
    text += b' ' * (-len(text) % 4)
    blob = struct.pack('<4sII', b'glTF', 2, 28 + len(text) + len(w.b)) + struct.pack('<I4s', len(text), b'JSON') + text + struct.pack('<I4s', len(w.b), b'BIN\0') + bytes(w.b)
    open(out, 'wb').write(blob)
    print(out, len(blob) // 1024, 'KB', len(CORE), 'huesos', len(animations), 'clips', info)


if __name__ == '__main__':
    assets, out = sys.argv[1], sys.argv[2]
    write(Character(assets, 'Male'), assets, f'{out}/baller_male.glb',
          [('Hair_Buzzed', 420, None), ('Hair_SimpleParted', 700, None), ('Hair_Buzzed', 420, 'Hair_Beard')])
    write(Character(assets, 'Female'), assets, f'{out}/baller_female.glb',
          [('Hair_Buns', 1000, None), ('Hair_Long', 1000, None), ('Hair_BuzzedFemale', 420, None)])
