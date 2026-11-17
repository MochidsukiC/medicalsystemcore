"""使い魔(Fairy)の .blend を MOD 用の JSON に書き出す。

実行:
  blender -b fairy_proto1_anim.blend --factory-startup --python tools/blender/export_familiar.py -- [出力パス]

.blend は読むだけで保存しない。座標は Blender (x,y,z) -> MC (x, z, -y) に変換し、
プレイヤーの足元 (Blender の (3,0,0)) を原点にする。1 Blender 単位 = 1 ブロック。
クリップ区間にキーが 1 つも無い回転・スケールの fcurve は、他クリップのキーの定数外挿が漏れないよう
ミュートして既定値(回転 0 / スケール 1)で書き出す。それ以外(location 等)のキー無しはエラーにする。
"""
import json
import math
import os
import sys

import bpy
from mathutils import Matrix, Quaternion, Vector

DEFAULT_OUT = os.path.normpath(os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "..", "..",
    "fabric", "src", "main", "resources", "assets", "medicalsystemcore", "familiar", "fairy.json"))

PLAYER_ORIGIN = Vector((3.0, 0.0, 0.0))
FPS = 24

# (start, end, loop) 両端を含む
CLIPS = {
    "idle": (1, 49, True),
    "guide": (61, 109, True),
    "appear": (121, 170, False),
    "leave": (171, 206, False),
}

MATERIALS = {
    "Fairy_fur": ("minecraft:textures/block/white_wool.png", False),
    "Fairy_eye": ("minecraft:textures/block/blue_wool.png", False),
    "Fairy_cheek": ("minecraft:textures/block/pink_wool.png", False),
    "Fairy_pink": ("minecraft:textures/block/pink_wool.png", False),
    "Fairy_white": ("minecraft:textures/block/white_concrete.png", False),
    "Fairy_wing": ("minecraft:textures/block/light_blue_stained_glass.png", True),
    "Fairy_cap": ("minecraft:textures/block/quartz_block_top.png", False),
    "MedicalBag_quartz_block_top": ("minecraft:textures/block/quartz_block_top.png", False),
    "Fairy_red": ("minecraft:textures/block/red_wool.png", False),
    "MedicalBag_red_wool": ("minecraft:textures/block/red_wool.png", False),
}

# Blender (x,y,z) -> MC (x, z, -y)
C = Matrix(((1, 0, 0, 0), (0, 0, 1, 0), (0, -1, 0, 0), (0, 0, 0, 1)))
C_INV = C.inverted()
C3 = C.to_3x3()


def conj(m):
    return C @ m @ C_INV


def r5(x):
    v = round(x, 5)
    return 0.0 if v == 0 else v


def trs(m):
    loc, q, s = m.decompose()
    return loc, q, s


def trs_list(loc, q, s):
    return [r5(loc.x), r5(loc.y), r5(loc.z), r5(q.x), r5(q.y), r5(q.z), r5(q.w), r5(s.x), r5(s.y), r5(s.z)]


def matrix_from_list(vals):
    t = Matrix.Translation(Vector(vals[0:3]))
    r = Quaternion((vals[6], vals[3], vals[4], vals[5])).to_matrix().to_4x4()
    s = Matrix.Diagonal(Vector((vals[7], vals[8], vals[9], 1.0)))
    return t @ r @ s


def action_fcurves(act):
    try:
        return list(act.fcurves)
    except AttributeError:
        out = []
        for layer in act.layers:
            for strip in layer.strips:
                for bag in strip.channelbags:
                    out.extend(bag.fcurves)
        return out


REST_VALUES = {"rotation_euler": lambda i: 0.0, "rotation_quaternion": lambda i: 1.0 if i == 0 else 0.0,
               "scale": lambda i: 1.0}


def mute_unkeyed(objs, cname, start, end):
    """[start,end] にキーが無い fcurve をミュートして既定値を入れる。戻り値はミュートした fcurve のリスト。"""
    muted = []
    try:
        for o in objs:
            for fc in action_fcurves(o.animation_data.action):
                if fc.mute or any(start <= k.co[0] <= end for k in fc.keyframe_points):
                    continue
                if fc.data_path not in REST_VALUES:
                    raise RuntimeError(f"クリップ {cname} の区間にキーが無い: {o.name} {fc.data_path}[{fc.array_index}]")
                fc.mute = True
                muted.append(fc)
                getattr(o, fc.data_path)[fc.array_index] = REST_VALUES[fc.data_path](fc.array_index)
                print(f"[rest] {cname} {o.name} {fc.data_path} {fc.array_index}")
    except Exception:
        unmute(muted)
        raise
    return muted


def unmute(muted):
    for fc in muted:
        fc.mute = False


def out_path():
    argv = sys.argv
    if "--" in argv:
        rest = argv[argv.index("--") + 1:]
        if rest:
            return os.path.abspath(rest[0])
    return DEFAULT_OUT


def main():
    scene = bpy.context.scene
    fairy = bpy.data.objects["Fairy"]
    anchor = bpy.data.objects["Fairy_Anchor"]
    assert fairy.parent == anchor, "Fairy の親が Fairy_Anchor ではない"

    # Fairy 配下(Fairy 自身を含む)を親が先の順で列挙
    subtree = []

    def walk(o):
        subtree.append(o)
        for ch in sorted(o.children, key=lambda c: c.name):
            walk(ch)

    walk(fairy)

    group_objs = [o for o in subtree if o.animation_data is not None and o.animation_data.action is not None]
    assert fairy in group_objs, "Fairy にアクションが無い"
    group_set = set(group_objs)

    def nearest_group(o, include_self):
        p = o if include_self else o.parent
        while p is not None:
            if p in group_set:
                return p
            p = p.parent
        return None

    groups = []
    for g in group_objs:
        parent = None if g is fairy else nearest_group(g, False)
        groups.append((g, parent))
        print(f"[group] {g.name} parent={parent.name if parent else None} "
              f"parent_inverse_identity={g.matrix_parent_inverse == Matrix.Identity(4)}")
    group_index = {g.name: i for i, (g, _) in enumerate(groups)}

    def rel_matrix(g, parent):
        base = anchor.matrix_world if parent is None else parent.matrix_world
        return base.inverted() @ g.matrix_world

    # ---- anchor ----
    scene.frame_set(CLIPS["idle"][0])
    anchor_b = Matrix.Translation(-PLAYER_ORIGIN) @ anchor.matrix_world
    a_loc, a_q, a_s = trs(conj(anchor_b))
    anchor_json = {"t": [r5(a_loc.x), r5(a_loc.y), r5(a_loc.z)],
                   "r": [r5(a_q.x), r5(a_q.y), r5(a_q.z), r5(a_q.w)],
                   "s": [r5(a_s.x), r5(a_s.y), r5(a_s.z)]}

    # ---- quads (静的。group 空間に焼き込む) ----
    quads = []
    used_materials = set()
    shifted_faces = 0
    clamped_faces = 0
    eps = 1e-6
    baked_centers = {}
    for o in subtree:
        if o.type != 'MESH':
            continue
        g = nearest_group(o, True)
        assert g is not None, f"{o.name} の group が見つからない"
        bake = g.matrix_world.inverted() @ o.matrix_world
        # Blender のローカル頂点 -> MC の group 空間
        vert_mat = C @ bake
        normal_mat = bake.to_3x3().inverted().transposed()
        me = o.data
        uv_layer = me.uv_layers.active
        assert uv_layer is not None, f"{o.name} に UV が無い"
        uvd = uv_layer.data
        vsum = Vector((0, 0, 0))
        for v in me.vertices:
            vsum += v.co
        baked_centers[o.name] = (g.name, vert_mat @ (vsum / len(me.vertices)), o)
        for poly in me.polygons:
            loops = list(poly.loop_indices)
            assert len(loops) == 4, f"{o.name} に四角形でない面がある"
            mat = me.materials[poly.material_index] if me.materials else None
            mname = mat.name if mat else None
            if mname not in MATERIALS:
                raise RuntimeError(f"未対応の material: {mname} ({o.name})")
            used_materials.add(mname)

            us = [uvd[li].uv.x for li in loops]
            vs = [uvd[li].uv.y for li in loops]
            fu = math.floor(min(us) + eps)
            fv = math.floor(min(vs) + eps)
            clamp = False
            if max(us) - fu > 1 + eps or max(vs) - fv > 1 + eps:
                if max(us) - min(us) <= 1 + eps and max(vs) - min(vs) <= 1 + eps:
                    # 幅は 1 以内だが整数境界をまたぐ: 最小値を 0 に寄せる(歪まない)
                    shifted_faces += 1
                    if max(us) - fu > 1 + eps:
                        fu = min(us)
                    if max(vs) - fv > 1 + eps:
                        fv = min(vs)
                else:
                    clamp = True
                    clamped_faces += 1
                    print(f"[warn] UV の幅が 1 を超えるためクランプ: {o.name} face {poly.index}")

            verts = []
            for li, u, v in zip(loops, us, vs):
                co = vert_mat @ me.vertices[me.loops[li].vertex_index].co
                uu = u - fu
                vv = v - fv
                if clamp:
                    uu = min(max(uu, 0.0), 1.0)
                    vv = min(max(vv, 0.0), 1.0)
                vv = 1.0 - vv
                verts.append([r5(co.x), r5(co.y), r5(co.z), r5(uu), r5(vv)])
            n = (C3 @ (normal_mat @ poly.normal)).normalized()
            quads.append({"g": g.name, "m": mname, "n": [r5(n.x), r5(n.y), r5(n.z)], "v": verts})

    # ---- clips ----
    clips_json = {}
    for cname, (start, end, loop) in CLIPS.items():
        frames = []
        prev_q = [None] * len(groups)
        muted = mute_unkeyed(group_objs, cname, start, end)
        try:
            for f in range(start, end + 1):
                scene.frame_set(f)
                row = []
                for j, (g, parent) in enumerate(groups):
                    loc, q, s = trs(conj(rel_matrix(g, parent)))
                    if prev_q[j] is not None and prev_q[j].dot(q) < 0:
                        q = -q
                    prev_q[j] = q
                    row.append(trs_list(loc, q, s))
                frames.append(row)
        finally:
            unmute(muted)
        clips_json[cname] = {"start": start, "end": end, "loop": loop, "frames": frames}

    data = {
        "format": 1,
        "fps": FPS,
        "source": os.path.basename(bpy.data.filepath),
        "anchor": anchor_json,
        "materials": {m: {"texture": MATERIALS[m][0], "translucent": MATERIALS[m][1]} for m in sorted(used_materials)},
        "groups": [{"name": g.name, "parent": p.name if p else None} for g, p in groups],
        "quads": quads,
        "clips": clips_json,
    }

    path = out_path()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(data, fp, ensure_ascii=False, separators=(",", ":"))

    # ---- 検算: JSON の値だけで合成した位置と Blender のワールド位置を比べる ----
    anchor_m = matrix_from_list(anchor_json["t"] + anchor_json["r"] + anchor_json["s"])
    parent_of = {g["name"]: g["parent"] for g in data["groups"]}
    max_err = 0.0
    for f, cname in ((155, "appear"), (61, "guide")):
        clip = clips_json[cname]
        row = clip["frames"][f - clip["start"]]
        muted = mute_unkeyed(group_objs, cname, clip["start"], clip["end"])
        try:
            scene.frame_set(f)

            def group_world(name):
                m = matrix_from_list(row[group_index[name]])
                p = parent_of[name]
                return (anchor_m if p is None else group_world(p)) @ m

            for oname in ("Head", "Eye_L", "EarIn_L"):
                gname, center_g, o = baked_centers[oname]
                me = o.data
                local_c = sum((v.co for v in me.vertices), Vector((0, 0, 0))) / len(me.vertices)
                expected = C3 @ ((o.matrix_world @ local_c) - PLAYER_ORIGIN)
                # baked_centers は 5 桁丸め前の値なので、JSON と同じ丸めを通す
                center_r = Vector([r5(c) for c in center_g])
                got = group_world(gname) @ center_r
                err = (got - expected).length
                max_err = max(max_err, err)
                print(f"[check] frame {f} {oname}: expected={tuple(round(c, 5) for c in expected)} "
                      f"got={tuple(round(c, 5) for c in got)} err={err:.2e}")
        finally:
            unmute(muted)
    assert max_err <= 1e-4, f"検算の誤差が大きい: {max_err}"

    size = os.path.getsize(path)
    print(f"[done] {path} size={size} groups={len(groups)} quads={len(quads)} "
          f"shifted_faces={shifted_faces} clamped_faces={clamped_faces} max_err={max_err:.2e}")
    print(f"[anchor] {anchor_json}")


main()
