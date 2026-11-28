const {initializeApp} = require("firebase-admin/app");
const {getFirestore} = require("firebase-admin/firestore");
const {getMessaging} = require("firebase-admin/messaging");
const {onDocumentCreated} = require("firebase-functions/v2/firestore");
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

// FCM delivery retention only. The Firestore session remains open until stopped.
const SESSION_NOTIFICATION_TTL_MS = 5 * 60 * 1000;

function sessionRefs(request, collection) {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Sign in to manage a capture session.");
  }
  const {familyId, sessionId} = request.data ?? {};
  if (typeof familyId !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(familyId) ||
      typeof sessionId !== "string" || !/^[a-f0-9]{32}$/.test(sessionId)) {
    throw new HttpsError("invalid-argument", "Invalid capture session.");
  }
  const family = getFirestore().collection("families").doc(familyId);
  return {familyId, sessionId, family, session: family.collection(collection).doc("current")};
}

async function stopCaptureSession(request, refs) {
  await getFirestore().runTransaction(async (tx) => {
    const family = (await tx.get(refs.family)).data();
    if (family?.parentUid !== request.auth.uid) {
      throw new HttpsError("permission-denied", "Only the paired parent can end a capture session.");
    }
    const current = (await tx.get(refs.session)).data();
    if (current?.sessionId === refs.sessionId && current.phase !== "ended") {
      tx.update(refs.session, {phase: "ended"});
    }
  });
}

function openCaptureSession(collection, command) {
  return onCall(async (request) => {
    const refs = sessionRefs(request, collection);
    const token = await getFirestore().runTransaction(async (tx) => {
      const family = (await tx.get(refs.family)).data();
      if (family?.parentUid !== request.auth.uid) {
        throw new HttpsError("permission-denied", "Only the paired parent can request capture.");
      }
      if (!family.childDeviceId || (family.active !== undefined && family.active !== true)) {
        throw new HttpsError("failed-precondition", "No active child pairing.");
      }
      const current = (await tx.get(refs.session)).data();
      if (current && current.phase !== "ended" && current.childUid === family.childDeviceId) {
        throw new HttpsError("already-exists", "A capture session is already open.");
      }
      const registration = await tx.get(refs.family.collection("messaging").doc(family.childDeviceId));
      const token = registration.get("token");
      if (!token) {
        throw new HttpsError("failed-precondition", "The child has no messaging token.");
      }
      tx.set(refs.session, {
        sessionId: refs.sessionId,
        childUid: family.childDeviceId,
        phase: "requested",
        latest: -1,
      });
      return token;
    });

    try {
      await getMessaging().send({
        token,
        data: {
          command,
          familyId: refs.familyId,
          sessionId: refs.sessionId,
        },
        android: {priority: "high", ttl: SESSION_NOTIFICATION_TTL_MS},
      });
    } catch (error) {
      await stopCaptureSession(request, refs);
      if (error.code === "messaging/registration-token-not-registered") {
        throw new HttpsError("failed-precondition", "Reopen Guardian on the child device.");
      }
      throw error;
    }

    return {opened: true};
  });
}

function closeCaptureSession(collection) {
  return onCall(async (request) => {
    await stopCaptureSession(request, sessionRefs(request, collection));
    return {closed: true};
  });
}

exports.openAudioSession = openCaptureSession("audioSessions", "audio_request");
exports.closeAudioSession = closeCaptureSession("audioSessions");
exports.openScreenSession = openCaptureSession("screenSessions", "screen_request");
exports.closeScreenSession = closeCaptureSession("screenSessions");

const CAMERA_REQUEST_MS = 120_000;

exports.requestCameraSnapshot = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Sign in to request a snapshot.");
  }
  const {familyId, facing} = request.data ?? {};
  if (typeof familyId !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(familyId) ||
      !["front", "back"].includes(facing)) {
    throw new HttpsError("invalid-argument", "Invalid snapshot request.");
  }

  const db = getFirestore();
  const familyRef = db.collection("families").doc(familyId);
  const snapshot = familyRef.collection("cameraRequests").doc();
  const token = await db.runTransaction(async (tx) => {
    const family = (await tx.get(familyRef)).data();
    if (family?.parentUid !== request.auth.uid) {
      throw new HttpsError("permission-denied", "Only the paired parent can request a snapshot.");
    }
    if (!family.childDeviceId || (family.active !== undefined && family.active !== true)) {
      throw new HttpsError("failed-precondition", "No active child pairing.");
    }
    const registration = await tx.get(familyRef.collection("messaging").doc(family.childDeviceId));
    const token = registration.get("token");
    if (!token) {
      throw new HttpsError("failed-precondition", "The child has no messaging token.");
    }
    tx.create(snapshot, {
      childUid: family.childDeviceId,
      facing,
      expiresAt: new Date(Date.now() + CAMERA_REQUEST_MS),
      status: "pending",
    });
    return token;
  });

  try {
    await getMessaging().send({
      token,
      data: {command: "camera_snapshot", familyId, photoId: snapshot.id},
      android: {priority: "high", ttl: CAMERA_REQUEST_MS},
    });
  } catch (error) {
    await snapshot.delete();
    if (error.code === "messaging/registration-token-not-registered") {
      throw new HttpsError("failed-precondition", "Reopen Guardian on the child device.");
    }
    throw error;
  }
  return {photoId: snapshot.id};
});


exports.notifyParentOfImageAlert = onDocumentCreated({
  document: "families/{familyId}/imageAlerts/{alertId}",
  retry: true,
}, async (event) => {
  const {familyId, alertId} = event.params;
  const familyRef = getFirestore().collection("families").doc(familyId);
  const [familySnapshot, registration] = await Promise.all([
    familyRef.get(),
    familyRef.collection("imageAlertMessaging").doc("parent").get(),
  ]);
  const family = familySnapshot.data();
  const token = registration.get("token");
  if (!family?.childDeviceId || (family.active !== undefined && family.active !== true) || !token) return;

  try {
    await getMessaging().send({
      token,
      data: {type: "image_alert", familyId, alertId},
      android: {priority: "high", ttl: 24 * 60 * 60 * 1000},
    });
  } catch (error) {
    if (error.code !== "messaging/registration-token-not-registered") throw error;
  }
});
