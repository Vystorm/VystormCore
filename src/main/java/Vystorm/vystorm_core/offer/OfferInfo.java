package Vystorm.vystorm_core.offer;

/**
 * What {@code /vadmin links} shows about one offer: the contract, the plugin behind it, its priority, the contract
 * version it implements and whether it can answer right now.
 *
 * @since 0.88.2
 */
public record OfferInfo(String contract, String plugin, int priority, int version, boolean available) {}
