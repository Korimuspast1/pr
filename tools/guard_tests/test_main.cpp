#include <cstdio>

#include "test_framework.h"

void testSha512Vectors();
void testHmac();
void testHkdf();
void testConstantTime();

void testEd25519RfcVectors();
void testEd25519RejectsBadInput();
void testEd25519SignRoundTrip();
void testEd25519SelfTest();
void testX25519SelfTest();
void testX25519SharedSecret();

void testSrpParity();
void testSrpWrongPassword();
void testSrpDeterministic();
void testSrpRejectsZeroServerB();
void testLicenseDecodeAndVerify();
void testLicenseExpiry();
void testLicenseTamper();
void testLicenseDaysRemaining();
void testEngineTokenSummary();
void testLeaseSeal();
void testFingerprint();
void testSelfTest();
void testAttestReadsV2Certificate();
void testAttestRejectsUnsignedApk();
void testAttestTraceAndHookProbes();
void testSessionKeyDerivationIsBoundsBound();
void testSessionTicketNeedsLicenceAndIntegrity();
void testSessionTicketExpires();
void testSessionTicketDiesWithTheLicence();



int main() {
    std::printf("== guard host tests\n");

    RUN_TEST(testSha512Vectors);
    RUN_TEST(testHmac);
    RUN_TEST(testHkdf);
    RUN_TEST(testConstantTime);

    RUN_TEST(testEd25519RfcVectors);
    RUN_TEST(testEd25519RejectsBadInput);
    RUN_TEST(testEd25519SignRoundTrip);
    RUN_TEST(testEd25519SelfTest);
    RUN_TEST(testX25519SelfTest);
    RUN_TEST(testX25519SharedSecret);

    RUN_TEST(testSrpParity);
    RUN_TEST(testSrpWrongPassword);
    RUN_TEST(testSrpDeterministic);
    RUN_TEST(testSrpRejectsZeroServerB);

    RUN_TEST(testLicenseDecodeAndVerify);
    RUN_TEST(testLicenseExpiry);
    RUN_TEST(testLicenseTamper);
    RUN_TEST(testLicenseDaysRemaining);
    RUN_TEST(testEngineTokenSummary);
    RUN_TEST(testLeaseSeal);
    RUN_TEST(testFingerprint);
    RUN_TEST(testSelfTest);
    RUN_TEST(testAttestReadsV2Certificate);
    RUN_TEST(testAttestRejectsUnsignedApk);
    RUN_TEST(testAttestTraceAndHookProbes);
    RUN_TEST(testSessionKeyDerivationIsBoundsBound);
    RUN_TEST(testSessionTicketNeedsLicenceAndIntegrity);
    RUN_TEST(testSessionTicketExpires);
    RUN_TEST(testSessionTicketDiesWithTheLicence);

    if (gtest::failures() == 0) {
        std::printf("OK: all guard checks passed\n");
        return 0;
    }
    std::printf("FAILED: %d check(s)\n", gtest::failures());
    return 1;
}
