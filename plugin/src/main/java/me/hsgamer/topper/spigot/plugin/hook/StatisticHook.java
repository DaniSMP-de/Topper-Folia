package me.hsgamer.topper.spigot.plugin.hook;

import io.github.projectunified.minelib.plugin.base.Loadable;
import me.hsgamer.topper.spigot.plugin.TopperPlugin;
import me.hsgamer.topper.spigot.plugin.manager.ValueProviderManager;
import me.hsgamer.topper.spigot.value.statistic.StatisticValueProvider;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Optional;
import java.util.stream.Collectors;

@SuppressWarnings("unused")
public class StatisticHook implements Loadable {
    private final TopperPlugin plugin;

    public StatisticHook(TopperPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void load() {
        plugin.get(ValueProviderManager.class).register(map -> {
            String statisticName = Optional.ofNullable(map.get("statistic"))
                    .map(Object::toString)
                    .orElse("");

            Collection<String> materials = Optional.ofNullable(map.get("materials"))
                    .map(Object::toString)
                    .map(s -> Arrays.stream(s.split(","))
                            .map(String::trim)
                            .collect(Collectors.<String>toList()))
                    .orElse(Collections.emptyList());

            Collection<String> entityTypes = Optional.ofNullable(map.get("entities"))
                    .map(Object::toString)
                    .map(s -> Arrays.stream(s.split(","))
                            .map(String::trim)
                            .collect(Collectors.<String>toList()))
                    .orElse(Collections.emptyList());

            return StatisticValueProvider.fromRaw(statisticName, materials, entityTypes);
        }, "statistic", "stat");
    }
}