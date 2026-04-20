package me.hsgamer.topper.spigot.value.statistic;

import me.hsgamer.topper.value.core.ValueProvider;
import me.hsgamer.topper.value.core.ValueWrapper;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileReader;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class StatisticValueProvider implements ValueProvider<UUID, Integer> {
    private static final Map<String, String> STAT_NAME_REMAP = new HashMap<>();

    static {
        STAT_NAME_REMAP.put("play_one_minute", "play_time");
    }

    private final Function<UUID, ValueWrapper<Integer>> getFunction;

    private StatisticValueProvider(@NotNull Function<UUID, ValueWrapper<Integer>> getFunction) {
        this.getFunction = getFunction;
    }

    private static String readFile(File file) {
        try (FileReader reader = new FileReader(file)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int read;
            while ((read = reader.read(buf)) != -1) {
                sb.append(buf, 0, read);
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static int extractJsonInt(String json, String key) {
        String searchKey = "\"" + key + "\"";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex == -1) return 0;

        int colonIndex = json.indexOf(':', keyIndex + searchKey.length());
        if (colonIndex == -1) return 0;

        int start = colonIndex + 1;
        while (start < json.length() && json.charAt(start) == ' ') start++;

        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) end++;

        if (start == end) return 0;
        try {
            return Integer.parseInt(json.substring(start, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int readStatFromFile(UUID uuid, Statistic statistic, Material material, EntityType entityType) {
        File worldFolder = Bukkit.getWorlds().get(0).getWorldFolder();
        File statsFile = new File(worldFolder, "stats" + File.separator + uuid.toString() + ".json");
        if (!statsFile.exists()) return 0;

        String json = readFile(statsFile);
        if (json == null) return 0;

        String statName = statistic.name().toLowerCase(Locale.ENGLISH);

        String category;
        String subKey;
        switch (statistic.getType()) {
            case BLOCK:
                category = "minecraft:mined";
                subKey = material != null ? "minecraft:" + material.name().toLowerCase(Locale.ENGLISH) : null;
                break;
            case ITEM:
                category = "minecraft:" + statName;
                subKey = material != null ? "minecraft:" + material.name().toLowerCase(Locale.ENGLISH) : null;
                break;
            case ENTITY:
                category = "minecraft:" + statName;
                subKey = entityType != null ? "minecraft:" + entityType.name().toLowerCase(Locale.ENGLISH) : null;
                break;
            default:
                category = "minecraft:custom";
                subKey = "minecraft:" + STAT_NAME_REMAP.getOrDefault(statName, statName);
                break;
        }

        if (subKey != null) {
            int categoryIndex = json.indexOf("\"" + category + "\"");
            if (categoryIndex != -1) {
                int braceOpen = json.indexOf('{', categoryIndex);
                int braceClose = json.indexOf('}', braceOpen);
                if (braceOpen != -1 && braceClose != -1) {
                    String categoryBlock = json.substring(braceOpen, braceClose + 1);
                    int result = extractJsonInt(categoryBlock, subKey);
                    if (result != 0) return result;
                }
            }
        }

        // Fallback: 1.12 format
        String legacyKey = "stat.minecraft." + statName;
        if (material != null) {
            legacyKey += "." + material.name().toLowerCase(Locale.ENGLISH);
        } else if (entityType != null) {
            legacyKey += "." + entityType.name().toLowerCase(Locale.ENGLISH);
        }
        return extractJsonInt(json, legacyKey);
    }

    private static int getStatistic(UUID uuid, Statistic statistic) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getStatistic(statistic);
        return readStatFromFile(uuid, statistic, null, null);
    }

    private static int getStatistic(UUID uuid, Statistic statistic, Material material) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getStatistic(statistic, material);
        return readStatFromFile(uuid, statistic, material, null);
    }

    private static int getStatistic(UUID uuid, Statistic statistic, EntityType entityType) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getStatistic(statistic, entityType);
        return readStatFromFile(uuid, statistic, null, entityType);
    }

    private static <T> StatisticValueProvider collection(Collection<T> collection, BiFunction<UUID, T, Integer> mapper) {
        return new StatisticValueProvider(uuid -> {
            int total = 0;
            for (T entry : collection) {
                if (entry == null) return ValueWrapper.error("Null values provided");
                try {
                    Integer value = mapper.apply(uuid, entry);
                    if (value == null) return ValueWrapper.error("The raw value is null");
                    total += value;
                } catch (Throwable e) {
                    return ValueWrapper.error("An error occurred while getting the value for " + entry, e);
                }
            }
            return ValueWrapper.handled(total);
        });
    }

    private static <T> StatisticValueProvider cachedCollection(Supplier<Stream<T>> supplier, BiFunction<UUID, T, Integer> mapper) {
        return new StatisticValueProvider(new Function<UUID, ValueWrapper<Integer>>() {
            private final AtomicReference<Collection<T>> cachedEntriesRef = new AtomicReference<>();

            private Collection<T> getCachedEntries(UUID uuid) {
                Collection<T> cachedEntries = cachedEntriesRef.get();
                if (cachedEntries == null) {
                    cachedEntries = supplier.get()
                            .filter(Objects::nonNull)
                            .filter(entry -> {
                                try {
                                    return mapper.apply(uuid, entry) != null;
                                } catch (Throwable e) {
                                    return false;
                                }
                            })
                            .collect(Collectors.toList());
                    cachedEntriesRef.set(cachedEntries);
                }
                return cachedEntries;
            }

            @Override
            public ValueWrapper<Integer> apply(UUID uuid) {
                int total = getCachedEntries(uuid).stream()
                        .filter(Objects::nonNull)
                        .map(entry -> {
                            try {
                                return mapper.apply(uuid, entry);
                            } catch (Throwable e) {
                                return null;
                            }
                        })
                        .filter(Objects::nonNull)
                        .reduce(0, Integer::sum);
                return ValueWrapper.handled(total);
            }
        });
    }

    private static ValueProvider<UUID, Double> toDouble(StatisticValueProvider provider) {
        return (uuid, callback) -> provider.accept(uuid, wrapper -> {
            if (wrapper.isHandled()) {
                callback.accept(ValueWrapper.handled(wrapper.value == null ? null : wrapper.value.doubleValue()));
            } else {
                callback.accept(ValueWrapper.copyNullWrapper(wrapper));
            }
        });
    }

    public static StatisticValueProvider of(Statistic statistic) {
        return new StatisticValueProvider(uuid -> {
            try {
                return ValueWrapper.handled(getStatistic(uuid, statistic));
            } catch (Throwable e) {
                return ValueWrapper.error("An error occurred while getting the value for " + statistic, e);
            }
        });
    }

    public static StatisticValueProvider ofMaterial(Statistic statistic, Collection<Material> materials) {
        return collection(materials, (uuid, material) -> getStatistic(uuid, statistic, material));
    }

    public static StatisticValueProvider ofEntity(Statistic statistic, Collection<EntityType> entityTypes) {
        return collection(entityTypes, (uuid, entity) -> getStatistic(uuid, statistic, entity));
    }

    public static StatisticValueProvider ofMaterial(Statistic statistic) {
        return cachedCollection(
                () -> Arrays.stream(Material.values()).filter(m -> !m.name().startsWith("LEGACY_")),
                (uuid, material) -> getStatistic(uuid, statistic, material)
        );
    }

    public static StatisticValueProvider ofEntity(Statistic statistic) {
        return cachedCollection(
                () -> Arrays.stream(EntityType.values()),
                (uuid, entity) -> getStatistic(uuid, statistic, entity)
        );
    }

    public static ValueProvider<UUID, Double> fromRaw(String statistic, Collection<String> materials, Collection<String> entityTypes) {
        Statistic stat = Optional.ofNullable(statistic)
                .map(String::toUpperCase)
                .flatMap(s -> {
                    try {
                        return Optional.of(Statistic.valueOf(s));
                    } catch (IllegalArgumentException e) {
                        return Optional.empty();
                    }
                })
                .orElse(null);
        if (stat == null) {
            return ValueProvider.error("Invalid statistic: " + statistic);
        }

        switch (stat.getType()) {
            case BLOCK:
            case ITEM:
                if (materials.isEmpty()) return toDouble(ofMaterial(stat));
                return toDouble(ofMaterial(stat, materials.stream()
                        .map(Material::matchMaterial)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList())));
            case ENTITY:
                if (entityTypes.isEmpty()) return toDouble(ofEntity(stat));
                return toDouble(ofEntity(stat, entityTypes.stream()
                        .map(String::toUpperCase)
                        .flatMap(s -> {
                            try {
                                return Stream.of(EntityType.valueOf(s));
                            } catch (IllegalArgumentException e) {
                                return Stream.empty();
                            }
                        })
                        .collect(Collectors.toList())));
            default:
                return toDouble(of(stat));
        }
    }

    @Override
    public void accept(UUID uuid, Consumer<ValueWrapper<Integer>> callback) {
        callback.accept(getFunction.apply(uuid));
    }
}