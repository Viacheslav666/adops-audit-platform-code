"""Cross-language OIDC principal acceptance and exact byte vectors."""
import hashlib
import unittest

from preprovision_oidc import principal_for


class PrincipalTest(unittest.TestCase):
    def test_exact_unicode_and_spaces(self):
        for issuer, subject in [
            ("https://issuer.example.com/", "Case-Sensitive-Ё-user"),
            (" https://issuer.example.com/ ", "  A\u00a0字😀  "),
            ("x" * 2048, "é" * 512),
            ("😀" * 512, "😀" * 256),
        ]:
            a, b = issuer.encode("utf8"), subject.encode("utf8")
            expected = "oidc:" + hashlib.sha256(
                len(a).to_bytes(4, "big") + a + len(b).to_bytes(4, "big") + b
            ).hexdigest()
            self.assertEqual(expected, principal_for(issuer, subject))

    def test_no_normalization(self):
        identity = principal_for("https://issuer.example.com/", "Á字")
        self.assertNotEqual(identity, principal_for("https://issuer.example.com", "Á字"))
        self.assertNotEqual(identity, principal_for("https://issuer.example.com/", "A\u0301字"))
        self.assertNotEqual(identity, principal_for("https://issuer.example.com/", " Á字"))
        self.assertNotEqual(identity, principal_for("https://issuer.example.com/", "á字"))

    def test_reject_invalid_issuer_and_subject(self):
        for invalid in [None, 42, "", " ", "\u00a0\u2003\u3000", "a\x00b",
                        "a\x1fb", "a\x7fb", "a\x85b", "a\x9fb", "\ud800"]:
            with self.subTest(invalid=repr(invalid)):
                with self.assertRaises((ValueError, UnicodeError)):
                    principal_for(invalid, "valid")
                with self.assertRaises((ValueError, UnicodeError)):
                    principal_for("valid", invalid)

    def test_utf8_byte_boundaries(self):
        for issuer, subject in [("é" * 1025, "ok"), ("ok", "é" * 513),
                                ("x" * 2049, "ok"), ("ok", "x" * 1025)]:
            with self.assertRaises(ValueError):
                principal_for(issuer, subject)


if __name__ == "__main__":
    unittest.main()
