package ru.colonyplan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Read the anchor alone, without instantiating every structure in a style. */
final class BlueprintIndex {
    private static final Pattern LEVEL = Pattern.compile("[0-9]+\\.blueprint$");
    private static final Pattern FIRST = Pattern.compile(".*[^0-9]1\\.blueprint");

    record Entry(String path, int maxLevel, String id, CompoundTag tile) {}

    static String atLevel(String path, int level) {
        return LEVEL.matcher(path.replace('\\', '/')).replaceFirst(level + ".blueprint");
    }

    static boolean safe(String path) {
        if (path.length() > 256 || !LEVEL.matcher(path).find() || path.indexOf(':') >= 0
                || path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) return false;
        for (String segment : path.split("/")) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) return false;
        }
        return true;
    }

    static List<Entry> scan(Path root) {
        List<Entry> result = new ArrayList<>();
        try (var files = Files.walk(root, 12)) {
            files.filter(file -> FIRST.matcher(file.getFileName().toString()).matches())
                    .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    .forEach(file -> {
                        String path = root.relativize(file).toString().replace('\\', '/');
                        if (!safe(path)) return;
                        try {
                            Entry entry = inspect(file, path);
                            if (entry != null) result.add(entry);
                        } catch (IOException | RuntimeException invalid) {
                            System.getLogger("colonyplan").log(System.Logger.Level.WARNING,
                                    "Cannot index " + path, invalid);
                        }
                    });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }

    private static Entry inspect(Path file, String path) throws IOException {
        CompoundTag data = NbtIo.readCompressed(file, NbtAccounter.create(16L << 20));
        var palette = data.getList("palette", Tag.TAG_COMPOUND);
        var point = data.getCompound("optional_data").getCompound("structurize").getCompound("primary_offset");
        var tiles = data.getList("tile_entities", Tag.TAG_COMPOUND);
        if (point.isEmpty()) {
            // Older packs often omit the offset if there is only one possible hut.
            for (int i = 0; i < tiles.size(); i++) {
                var tile = tiles.getCompound(i);
                if (!"minecolonies:colonybuilding".equals(tile.getString("id"))) continue;
                if (!point.isEmpty()) return null;
                point = tile;
            }
            if (point.isEmpty()) return null;
        }
        int x = point.getInt("x"), y = point.getInt("y"), z = point.getInt("z");
        int sx = data.getShort("size_x"), sy = data.getShort("size_y"), sz = data.getShort("size_z");
        if (x < 0 || x >= sx || y < 0 || y >= sy || z < 0 || z >= sz) return null;
        // Structurize v1 stores X fastest, then Z, then Y. Even indices occupy the high short.
        int[] blocks = data.getIntArray("blocks");
        long index = ((long)y * sz + z) * sx + x;
        if (index >= 2L * blocks.length) return null;
        int packed = blocks[(int)(index / 2)];
        int key = (index & 1) == 0 ? packed >>> 16 : packed & 65535;
        String id = palette.getCompound(key).getString("Name");
        if (id.isBlank()) return null;
        CompoundTag anchor = new CompoundTag();
        for (int i = 0; i < tiles.size(); i++) {
            var tile = tiles.getCompound(i);
            if (tile.getInt("x") == x && tile.getInt("y") == y && tile.getInt("z") == z) {
                anchor = tile;
                break;
            }
        }
        int max = 1;
        while (max < 9 && Files.isRegularFile(file.resolveSibling(atLevel(file.getFileName().toString(), max + 1)),
                LinkOption.NOFOLLOW_LINKS)) max++;
        return new Entry(path, max, id, anchor);
    }
}
