package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 使い魔のモデルデータ(assets/medicalsystemcore/familiar/fairy.json。tools/blender/export_familiar.py の出力)。
 * 読み込み後は変更しない。配列を含むが、公開しているのは読み取り専用の使い方(コピーせずに参照)のみ。
 *
 * <p>座標系: yaw 0 のとき正面 +Z、上 +Y、左 +X、単位はブロック。anchor はプレイヤー足元基準。
 * group は親が先に並び、クリップの各フレームは group ごとの T・R・S(10 個の float: tx ty tz qx qy qz qw sx sy sz)で、
 * 親 group 空間(root は anchor 空間)での値。</p>
 */
public final class FamiliarModel {
    /** 1 group あたりの float の数。 */
    public static final int TRS_SIZE = 10;

    public record Material(Identifier texture, boolean translucent) {
    }

    /** group 空間の頂点 4 つ(x y z u v ×4)と法線を持つ面。巻き順は外向き CCW。 */
    public record Quad(int group, float nx, float ny, float nz, float[] vertices) {
    }

    /** frames[フレーム番号 - start][group * TRS_SIZE + i]。 */
    public record Clip(String name, int start, int end, boolean loop, float[][] frames) {
        /** 再生時間(秒)。 */
        public double durationSeconds(int fps) {
            return (end - start) / (double) fps;
        }
    }

    private final int fps;
    private final List<String> groupNames;
    private final int[] groupParents;
    private final float[] anchor;
    private final List<Material> materials;
    private final List<List<Quad>> quadsByMaterial;
    private final Map<String, Clip> clips;

    private FamiliarModel(int fps, List<String> groupNames, int[] groupParents, float[] anchor,
                          List<Material> materials, List<List<Quad>> quadsByMaterial, Map<String, Clip> clips) {
        this.fps = fps;
        this.groupNames = List.copyOf(groupNames);
        this.groupParents = groupParents;
        this.anchor = anchor;
        this.materials = List.copyOf(materials);
        this.quadsByMaterial = quadsByMaterial.stream().map(List::copyOf).toList();
        this.clips = Map.copyOf(clips);
    }

    public int fps() {
        return fps;
    }

    public int groupCount() {
        return groupNames.size();
    }

    /** group の親の index(root は -1)。 */
    public int parentOf(int group) {
        return groupParents[group];
    }

    public List<Material> materials() {
        return materials;
    }

    public List<Quad> quadsOf(int material) {
        return quadsByMaterial.get(material);
    }

    /** 名前のクリップ。無ければ読み込み時に失敗しているので、ここでは必ず存在する(guide / appear / leave)。 */
    public Clip clip(String name) {
        return clips.get(name);
    }

    /** anchor(プレイヤー足元基準の TRS)の行列。 */
    public Matrix4f anchorMatrix() {
        return new Matrix4f().translationRotateScale(
                anchor[0], anchor[1], anchor[2],
                anchor[3], anchor[4], anchor[5], anchor[6],
                anchor[7], anchor[8], anchor[9]);
    }

    /**
     * JSON を読み込む。形式が想定と違えば例外を投げる(呼び出し側がログに出して描画しない)。
     * 必須のクリップ: guide / appear / leave。
     */
    public static FamiliarModel parse(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        int format = root.get("format").getAsInt();
        if (format != 1) {
            throw new IllegalArgumentException("unsupported familiar model format: " + format);
        }
        int fps = root.get("fps").getAsInt();

        // anchor
        JsonObject anchorJson = root.getAsJsonObject("anchor");
        float[] t = floats(anchorJson.getAsJsonArray("t"), 3);
        float[] r = floats(anchorJson.getAsJsonArray("r"), 4);
        float[] s = floats(anchorJson.getAsJsonArray("s"), 3);
        float[] anchor = {t[0], t[1], t[2], r[0], r[1], r[2], r[3], s[0], s[1], s[2]};

        // groups(親が先)
        JsonArray groupsJson = root.getAsJsonArray("groups");
        List<String> groupNames = new ArrayList<>();
        int[] parents = new int[groupsJson.size()];
        Map<String, Integer> groupIndex = new HashMap<>();
        for (int i = 0; i < groupsJson.size(); i++) {
            JsonObject group = groupsJson.get(i).getAsJsonObject();
            String name = group.get("name").getAsString();
            JsonElement parent = group.get("parent");
            if (parent == null || parent.isJsonNull()) {
                parents[i] = -1;
            } else {
                Integer parentIndex = groupIndex.get(parent.getAsString());
                if (parentIndex == null) {
                    throw new IllegalArgumentException("group " + name + " has parent " + parent.getAsString() + " which is not defined before it");
                }
                parents[i] = parentIndex;
            }
            groupNames.add(name);
            groupIndex.put(name, i);
        }
        if (groupNames.isEmpty() || parents[0] != -1) {
            throw new IllegalArgumentException("the first group must be the root");
        }

        // materials
        JsonObject materialsJson = root.getAsJsonObject("materials");
        List<Material> materials = new ArrayList<>();
        Map<String, Integer> materialIndex = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : materialsJson.entrySet()) {
            JsonObject material = entry.getValue().getAsJsonObject();
            Identifier texture = Identifier.tryParse(material.get("texture").getAsString());
            if (texture == null) {
                throw new IllegalArgumentException("material " + entry.getKey() + " has an invalid texture id");
            }
            materialIndex.put(entry.getKey(), materials.size());
            materials.add(new Material(texture, material.get("translucent").getAsBoolean()));
        }

        // quads
        List<List<Quad>> quadsByMaterial = new ArrayList<>();
        for (int i = 0; i < materials.size(); i++) {
            quadsByMaterial.add(new ArrayList<>());
        }
        for (JsonElement element : root.getAsJsonArray("quads")) {
            JsonObject quad = element.getAsJsonObject();
            String groupName = quad.get("g").getAsString();
            String materialName = quad.get("m").getAsString();
            Integer group = groupIndex.get(groupName);
            Integer material = materialIndex.get(materialName);
            if (group == null || material == null) {
                throw new IllegalArgumentException("quad refers to unknown group " + groupName + " or material " + materialName);
            }
            float[] n = floats(quad.getAsJsonArray("n"), 3);
            JsonArray verticesJson = quad.getAsJsonArray("v");
            if (verticesJson.size() != 4) {
                throw new IllegalArgumentException("quad must have 4 vertices");
            }
            float[] vertices = new float[20];
            for (int v = 0; v < 4; v++) {
                float[] vertex = floats(verticesJson.get(v).getAsJsonArray(), 5);
                System.arraycopy(vertex, 0, vertices, v * 5, 5);
            }
            quadsByMaterial.get(material).add(new Quad(group, n[0], n[1], n[2], vertices));
        }

        // clips
        int groupCount = groupNames.size();
        Map<String, Clip> clips = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("clips").entrySet()) {
            JsonObject clip = entry.getValue().getAsJsonObject();
            int start = clip.get("start").getAsInt();
            int end = clip.get("end").getAsInt();
            JsonArray framesJson = clip.getAsJsonArray("frames");
            if (framesJson.size() != end - start + 1 || end <= start) {
                throw new IllegalArgumentException("clip " + entry.getKey() + " has " + framesJson.size() + " frames for range " + start + ".." + end);
            }
            float[][] frames = new float[framesJson.size()][];
            for (int f = 0; f < frames.length; f++) {
                JsonArray row = framesJson.get(f).getAsJsonArray();
                if (row.size() != groupCount) {
                    throw new IllegalArgumentException("clip " + entry.getKey() + " frame " + f + " has " + row.size() + " groups, expected " + groupCount);
                }
                frames[f] = new float[groupCount * TRS_SIZE];
                for (int g = 0; g < groupCount; g++) {
                    float[] trs = floats(row.get(g).getAsJsonArray(), TRS_SIZE);
                    System.arraycopy(trs, 0, frames[f], g * TRS_SIZE, TRS_SIZE);
                }
            }
            clips.put(entry.getKey(), new Clip(entry.getKey(), start, end, clip.get("loop").getAsBoolean(), frames));
        }
        for (String required : List.of("guide", "appear", "leave")) {
            if (!clips.containsKey(required)) {
                throw new IllegalArgumentException("missing clip: " + required);
            }
        }

        return new FamiliarModel(fps, groupNames, parents, anchor, materials, quadsByMaterial, clips);
    }

    private static float[] floats(JsonArray array, int expected) {
        if (array.size() != expected) {
            throw new IllegalArgumentException("expected " + expected + " numbers but got " + array.size());
        }
        float[] result = new float[expected];
        for (int i = 0; i < expected; i++) {
            result[i] = array.get(i).getAsFloat();
        }
        return result;
    }
}
