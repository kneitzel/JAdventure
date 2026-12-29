package org.jadv.protocol.model;

/**
 * Server-defined base attributes.
 * @param id immutable key
 * @param label name shown to players
 * @param description creation hint
 * @param heightCm height in centimetres
 * @param radiusCm footprint radius in centimetres
 * @param vision initial visual strength
 * @param visibility visibility percentage
 * @param model rendering reference
 * @param playable whether new characters may choose this race
 */
public record Race(String id, String label, String description, int heightCm, int radiusCm,
                   int vision, int visibility, String model, boolean playable) {}
