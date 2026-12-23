"""python3 -m unittest discover tools"""
import unittest

import translate


class Translate(unittest.TestCase):
    def test_texts_are_split_the_way_they_were_translated(self):
        """TranslationsTest.kt has a test of the same name with the same text."""
        text = "Adds an option\r\n  to hide ads.\n\n- First  thing\n• Second\u00a0thing:\nlast"
        self.assertEqual(["Adds an option to hide ads.", "First thing", "Second thing:", "last"], translate.lines_of(text))
        self.assertEqual("0bd2b26eeb2b", translate.key_of("Hide ads"))

    def test_names_become_features(self):
        lines = {"Hide story ring": True, "Hides the ring.": False}
        translate.known = dict
        found = translate.translate_part(lines, 0, 1, 1, lambda texts: ["טבעת הסיפור" if text == "Story ring" else "מסתיר את הטבעת." for text in texts])
        self.assertEqual({"הסתרת טבעת הסיפור", "מסתיר את הטבעת."}, set(found.values()))

    def test_nonsense_is_not_kept(self):
        self.assertTrue(translate.is_sound("Unlock 1080p streaming", "פתיחת שידור 1080p"))
        self.assertFalse(translate.is_sound("Unlock 1080p streaming", "פתיחת שידור"))
        self.assertFalse(translate.is_sound("Hide ads", "Hide ads"))
        self.assertFalse(translate.is_sound("Hide ads", "כן כן כן כן כן כן"))
        self.assertFalse(translate.is_sound("Removes premium", "מסיר כניסה ראשונה"))
        self.assertEqual("עובד עם 2026.24.0 ומעלה.", translate.polished("Works with 2026.24.0 and newer.", "עובד עם 2026. 24. 0 ומעלה."))
        self.assertEqual("שימוש ב-Mapbox, תיקון ל-Google", translate.polished("Use Mapbox, fix Google", "שימוש בMapbox, תיקון ל- Google"))
        self.assertEqual("הסתרת פוסטים", translate.polished("Hide posts", "הסתרת הודעות"))
        self.assertEqual("הסתרת הודעות", translate.polished("Hide messages", "הסתרת הודעותComment"))


if __name__ == "__main__":
    unittest.main()
