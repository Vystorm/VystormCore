package Vystorm.vystorm_core.poll.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** One anonymous, single-choice poll. Access on the server thread only. */
final class Poll {
    final String id;
    private int[] closedCounts;
    final String question;
    final List<String> options;
    final long deadline;
    private final Map<UUID, Integer> votes = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players vote on their own threads

    Poll(String input, long now, int seconds, int maxOptions, int maxLength) {
        this(java.util.Arrays.asList(input.split("\\|", -1)), now, seconds, maxOptions, maxLength);
    }

    Poll(List<String> fields, long now, int seconds, int maxOptions, int maxLength) {
        List<String> parts = fields.stream().map(String::strip).toList();
        if (seconds < 1 || parts.size() < 3 || parts.size() > maxOptions + 1
                || parts.stream().anyMatch(s -> s.isEmpty() || s.length() > maxLength)
                || parts.subList(1, parts.size()).stream().map(s -> s.toLowerCase(Locale.ROOT)).distinct().count() != parts.size() - 1)
            throw new IllegalArgumentException("Invalid poll");
        id = UUID.randomUUID().toString();
        question = parts.getFirst();
        options = List.copyOf(parts.subList(1, parts.size()));
        deadline = now + seconds * 1000L;
    }

    Poll(org.bukkit.configuration.ConfigurationSection data, boolean closed) {
        id = UUID.fromString(data.getString("id", "")).toString();
        question = java.util.Objects.requireNonNull(data.getString("question"));
        options = List.copyOf(data.getStringList("options"));
        deadline = data.getLong("deadline");
        if (options.size() < 2 || options.size() > 10 || question.isBlank()) throw new IllegalArgumentException("Invalid poll");
        if (closed) {
            closedCounts = data.getIntegerList("counts").stream().mapToInt(Integer::intValue).toArray();
            if (closedCounts.length != options.size()) throw new IllegalArgumentException("Invalid tally");
        } else {
            var ballots = data.getConfigurationSection("votes");
            if (ballots != null) for (String key : ballots.getKeys(false)) {
                int choice = ballots.getInt(key, -1);
                if (choice < 0 || choice >= options.size()) throw new IllegalArgumentException("Invalid vote");
                votes.put(UUID.fromString(key), choice);
            }
        }
    }

    private UUID ballot(UUID player) {
        return UUID.nameUUIDFromBytes((id + player).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    Integer choice(UUID player) { return votes.get(ballot(player)); }

    void restoreChoice(UUID player, Integer previous) {
        UUID key = ballot(player);
        if (previous == null) votes.remove(key); else votes.put(key, previous);
    }

    boolean voted(UUID player) { return votes.containsKey(ballot(player)); }

    void save(org.bukkit.configuration.ConfigurationSection data, boolean closed) {
        data.set("id", id);
        data.set("question", question);
        data.set("options", options);
        data.set("deadline", deadline);
        if (closed) data.set("counts", java.util.Arrays.stream(counts()).boxed().toList());
        else votes.forEach((voter, choice) -> data.set("votes." + voter, choice));
    }

    boolean vote(UUID player, int option, long now) {
        if (now >= deadline || option < 1 || option > options.size()) return false;
        votes.put(ballot(player), option - 1);
        return true;
    }

    int[] counts() {
        if (closedCounts != null) return closedCounts.clone();
        int[] counts = new int[options.size()];
        votes.values().forEach(i -> counts[i]++);
        return counts;
    }

    int voters() { return closedCounts == null ? votes.size() : java.util.Arrays.stream(closedCounts).sum(); }
}
