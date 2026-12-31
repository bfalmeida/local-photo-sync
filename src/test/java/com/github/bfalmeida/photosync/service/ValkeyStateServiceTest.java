package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ValkeyStateServiceTest {

    @Test
    void extractSessionIdsIgnoresPerSessionSubkeysAndOtherNamespaces() {
        Set<String> keys = Set.of(
                "ns:session:abc",
                "ns:session:abc:processed",
                "ns:session:abc:errors",
                "ns:session:abc:hashes",
                "ns:session:abc:stats",
                "ns:session:def",
                "other:session:ghi",
                "ns:session:"
        );

        Set<String> sessionIds = ValkeyStateService.extractSessionIds(keys, "ns:");

        assertEquals(Set.of("abc", "def"), sessionIds);
    }
}
