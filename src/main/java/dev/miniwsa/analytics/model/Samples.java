package dev.miniwsa.analytics.model;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

public record Samples(long total, int limit, long offset, List<ObjectNode> events) {}
