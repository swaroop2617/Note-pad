const { onCall, HttpsError } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");

admin.initializeApp();

/**
 * Sends a high-priority DATA-ONLY FCM push to the partner's Android device.
 * Because there is no "notification" block, Android wakes up
 * SilentPingMessagingService in the background without showing any notification.
 */
exports.sendMissingYouPing = onCall(async (request) => {
  const { pairId, senderId } = request.data || {};
  if (!pairId || !senderId) {
    throw new HttpsError("invalid-argument", "Missing pairId or senderId.");
  }

  const snap = await admin.firestore().collection("pairs").doc(pairId).get();
  if (!snap.exists) {
    throw new HttpsError("not-found", "Pair not found.");
  }

  const pair = snap.data();
  let targetToken = null;

  if (pair.deviceAId === senderId) {
    targetToken = pair.deviceBToken;
  } else if (pair.deviceBId === senderId) {
    targetToken = pair.deviceAToken;
  } else {
    throw new HttpsError("permission-denied", "Sender is not part of this pair.");
  }

  if (!targetToken) {
    return { sent: false, reason: "Partner not linked yet." };
  }

  await admin.messaging().send({
    token: targetToken,
    data: {
      type: "missing_you",
      ts: String(Date.now()),
    },
    android: {
      priority: "high",
      ttl: 60 * 1000,
    },
  });

  return { sent: true };
});
