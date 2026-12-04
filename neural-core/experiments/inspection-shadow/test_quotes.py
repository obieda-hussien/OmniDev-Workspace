import unittest
from quotation_scope import mask_quoted, scoped_with_quotes

class QuotationTests(unittest.TestCase):
    def test_quote_pairs(self):
        for left,right in [('«','»'),('“','”'),('"','"'),('‘','’'),(chr(96),chr(96)),(chr(96)*3,chr(96)*3)]:
            self.assertEqual(mask_quoted('Inspect '+left+'do not read me'+right+'.'),
                             ('Inspect  QUOTEDSPAN .',True,True))
    def test_apostrophe_is_not_a_quote(self):
        self.assertEqual(mask_quoted("don't read"),("don't read",False,True))
    def test_unclosed_is_uncertain(self):
        self.assertEqual(scoped_with_quotes('Check “later', lambda x:x.casefold()),('uncertain',False))

if __name__=='__main__':
    unittest.main()
