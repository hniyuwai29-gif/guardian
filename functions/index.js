const {initializeApp} = require("firebase-admin/app");
const {getFirestore} = require("firebase-admin/firestore");
const {getMessaging} = require("firebase-admin/messaging");
const {HttpsError, onCall} = require("firebase-functions/v2/https");

initializeApp();

exports.lockChildNow = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Sign in to send a lock command.");
  }

  const familyId = request.data?.familyId;
  if (typeof familyId !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(familyId)) {
    throw new HttpsError("invalid-argument", "Invalid family ID.");
  }

  const familyRef = getFirestore().collection("families").doc(familyId);
  const family = (await familyRef.get()).data();
  if (family?.parentUid !== request.auth.uid) {
    throw new HttpsError("permission-denied", "Only the family parent can lock this device.");
  }
  if (!family.childDeviceId) {
    throw new HttpsError("failed-precondition", "No child is paired.");
  }

  const registration = await familyRef.collection("messaging").doc(family.childDeviceId).get();
  const token = registration.get("token");
  if (!token) {
    throw new HttpsError("failed-precondition", "The child has no messaging token.");
  }

  try {
    await getMessaging().send({
      token,
      data: {command: "lock_now", familyId, sentAt: String(Date.now())},
      android: {priority: "high", ttl: 5 * 60 * 1000},
    });
  } catch (error) {
    if (error.code === "messaging/registration-token-not-registered") {
      throw new HttpsError("failed-precondition", "Reopen Guardian on the child device.");
    }
    throw error;
  }

  return {accepted: true};
});
