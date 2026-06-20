package com.codelabchaos.synthoverseer.tools.exec;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecCommandToolTest {

    @Test
    void protectsSynthOverseerCommandHeadsFromRecursiveExec() {
        ExecCommandPolicy policy = ExecCommandPolicy.DEFAULT;
        assertTrue(policy.isProtectedCommand("os hello"));
        assertTrue(policy.isProtectedCommand("/os-village undo"));
        assertTrue(policy.isProtectedCommand("os-script run foo"));
        assertTrue(policy.isProtectedCommand("os-list"));
        assertTrue(policy.isProtectedCommand("osu"));
        assertTrue(policy.isProtectedCommand("undo"));
    }

    @Test
    void allowsGeneralAdminCommandsThroughExecBridge() {
        ExecCommandPolicy policy = ExecCommandPolicy.DEFAULT;
        assertFalse(policy.isProtectedCommand("weather rain"));
        assertFalse(policy.isProtectedCommand("time set day"));
        assertFalse(policy.isProtectedCommand("synth list"));
    }

    @Test
    void supportsCustomDataDrivenProtectedHeads() {
        ExecCommandPolicy policy = new ExecCommandPolicy(java.util.List.of("foo", "bar-*"));
        assertTrue(policy.isProtectedCommand("foo now"));
        assertTrue(policy.isProtectedCommand("bar-baz now"));
        assertFalse(policy.isProtectedCommand("os-village undo"));
    }
}
