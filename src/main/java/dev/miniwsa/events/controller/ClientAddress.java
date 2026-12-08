package dev.miniwsa.events.controller;

import dev.miniwsa.events.IngestionFailure;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

final class ClientAddress {
    private ClientAddress() {}

    static String normalize(String value, String location) {
        if (value.contains(":") && value.matches("[0-9a-fA-F:.]+")) {
            return normalizeIpv6(value, location);
        }
        String[] octets = value.split("\\.", -1);
        if (octets.length == 4 && Arrays.stream(octets).allMatch(ClientAddress::validOctet)) {
            return value;
        }
        throw IngestionFailure.invalid(location, "expected an IPv4 or IPv6 literal");
    }

    private static boolean validOctet(String value) {
        return value.matches("0|[1-9][0-9]{0,2}") && Integer.parseInt(value) <= 255;
    }

    private static String normalizeIpv6(String value, String location) {
        try {
            return InetAddress.getByName(value).getHostAddress();
        } catch (UnknownHostException invalidAddress) {
            throw IngestionFailure.invalid(location, "invalid IPv6 literal");
        }
    }
}
