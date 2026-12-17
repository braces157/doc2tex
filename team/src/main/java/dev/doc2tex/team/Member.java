package dev.doc2tex.team;

import java.util.UUID;

public record Member(UUID id, String name, String email, String role) {}
