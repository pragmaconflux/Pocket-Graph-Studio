import unittest
from xml.etree import ElementTree as ET
from check_stream_tests import BASE, verify


class Coverage(unittest.TestCase):
    def setUp(self):
        self.name = BASE + "StreamPreviewsTest"
        self.root = ET.Element("testsuite", name=self.name, tests="1", failures="0", errors="0", skipped="0")
        self.case = ET.SubElement(self.root, "testcase", name="skipsSymlinks")

    def test_missing_and_duplicate(self):
        self.assertRaises(ValueError, verify, [], {self.name})
        self.assertRaises(ValueError, verify, [self.root, self.root], {self.name})
        self.assertEqual((1, 1, 0), verify([self.root], {self.name}))

    def test_failure_even_if_summary_is_wrong(self):
        ET.SubElement(self.case, "failure")
        self.assertRaises(ValueError, verify, [self.root], {self.name})

    def test_extended_windows_link_fixture(self):
        name = BASE + "SharedFilesTest"
        self.root.set("name", name)
        self.root.set("skipped", "1")
        self.case.set("name", "theLaunchFolderLinksEveryPart")
        ET.SubElement(self.case, "skipped")
        self.assertEqual((1, 0, 1), verify([self.root], {name}, True))
        self.assertRaises(ValueError, verify, [self.root], {name}, False)

    def test_platform_skip(self):
        ET.SubElement(self.case, "skipped")
        self.root.set("skipped", "1")
        self.assertEqual((1, 0, 1), verify([self.root], {self.name}, True))
        self.assertRaises(ValueError, verify, [self.root], {self.name}, False)
        self.case.set("name", "different")
        self.assertRaises(ValueError, verify, [self.root], {self.name}, True)


if __name__ == "__main__":
    unittest.main()
