#!/usr/bin/env python3
"""Deterministic TAGRUN BLE visibility/transfer simulation (no Android build required)."""
from dataclasses import dataclass, field
import unittest

VISIBILITY_MS = 7000

@dataclass
class Phone:
    player_id: str
    holder: bool = False
    last_seen: dict = field(default_factory=dict)
    connected: set = field(default_factory=set)
    peer_cache: dict = field(default_factory=dict)
    pending: dict = field(default_factory=dict)
    owner_id: str = ""

    def scan(self, other, now_ms):
        self.last_seen[other.player_id] = now_ms
        self.connected.add(other.player_id)

    def receive_peer_identity(self, other, now_ms):
        seen = self.last_seen.get(other.player_id)
        if seen is not None and now_ms - seen <= VISIBILITY_MS and other.player_id in self.connected:
            self.peer_cache[other.player_id] = other.player_id
        else:
            self.peer_cache.pop(other.player_id, None)

    def directly_visible(self, target_id, now_ms):
        seen = self.last_seen.get(target_id)
        return (target_id in self.peer_cache and target_id in self.connected
                and seen is not None and 0 <= now_ms - seen <= VISIBILITY_MS)

    def manual_offer(self, target_id, now_ms):
        if not self.holder:
            return False
        if not self.directly_visible(target_id, now_ms):
            return False
        self.pending[target_id] = True
        return True

    def automatic_offer(self, target_id, now_ms):
        # The delayed automatic action performs the same fresh visibility check.
        return self.manual_offer(target_id, now_ms)

    def accept(self, target_id, now_ms):
        # Sender commits only if the target is still directly BLE-visible.
        if not self.pending.get(target_id) or not self.directly_visible(target_id, now_ms):
            self.pending.pop(target_id, None)
            return False
        self.pending.pop(target_id, None)
        self.holder = False
        self.owner_id = target_id
        return True

    def expire(self, now_ms):
        stale = [pid for pid, seen in self.last_seen.items()
                 if now_ms - seen > VISIBILITY_MS]
        for pid in stale:
            self.peer_cache.pop(pid, None)
            self.pending.pop(pid, None)

class BleVisibilitySimulationTests(unittest.TestCase):
    def setUp(self):
        self.a, self.b, self.c, self.d, self.e = [Phone(x, holder=(x == "A")) for x in "ABCDE"]

    def test_five_phones_only_directly_scanned_peers_are_listed(self):
        for phone in (self.b, self.c, self.d):
            self.a.scan(phone, 1000)
            self.a.receive_peer_identity(phone, 1000)
        # E appears in a remote roster but A never scans/connects to E.
        self.a.receive_peer_identity(self.e, 1000)
        self.assertEqual(set(self.a.peer_cache), {"B", "C", "D"})
        self.assertFalse(self.a.directly_visible("E", 1000))

    def test_manual_transfer_to_visible_peer_succeeds(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.assertTrue(self.a.manual_offer("B", 1500))

    def test_manual_transfer_to_unseen_peer_is_rejected(self):
        self.assertFalse(self.a.manual_offer("C", 1000))

    def test_peer_disappearing_before_manual_transfer_is_rejected(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.assertFalse(self.a.manual_offer("B", 9001))

    def test_peer_disappearing_before_automatic_offer_is_rejected(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.assertFalse(self.a.automatic_offer("B", 9001))

    def test_peer_disappearing_after_offer_cannot_receive_tag(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.assertTrue(self.a.manual_offer("B", 2000))
        self.assertFalse(self.a.accept("B", 10001))
        self.assertTrue(self.a.holder)
        self.assertEqual(self.a.owner_id, "")

    def test_expiry_removes_peer_from_visible_roster_and_pending_offer(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.a.pending["B"] = True
        self.a.expire(8001)
        self.assertNotIn("B", self.a.peer_cache)
        self.assertNotIn("B", self.a.pending)

    def test_visible_peer_can_accept_and_receive_tag(self):
        self.a.scan(self.b, 1000)
        self.a.receive_peer_identity(self.b, 1000)
        self.assertTrue(self.a.manual_offer("B", 1500))
        self.assertTrue(self.a.accept("B", 2000))
        self.assertFalse(self.a.holder)
        self.assertEqual(self.a.owner_id, "B")

if __name__ == "__main__":
    unittest.main(verbosity=2)
