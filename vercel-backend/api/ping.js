const admin = require("firebase-admin");

const COOLDOWN_MS = 20 * 1000; // 20-second gap to prevent spam

function getAdmin() {
  if (!admin.apps.length) {
    const raw = process.env.FIREBASE_SERVICE_ACCOUNT;
    if (!raw) {
      throw new Error("FIREBASE_SERVICE_ACCOUNT env var is missing");
    }

    let serviceAccount;
    const trimmed = raw.trim();
    if (trimmed.startsWith("{")) {
      serviceAccount = JSON.parse(trimmed);
    } else {
      // Also support base64-encoded JSON
      const decoded = Buffer.from(trimmed, "base64").toString("utf8");
      serviceAccount = JSON.parse(decoded);
    }

    if (serviceAccount.private_key) {
      serviceAccount.private_key = serviceAccount.private_key.replace(/\\n/g, "\n");
    }

    admin.initializeApp({
      credential: admin.credential.cert(serviceAccount),
    });
  }
  return admin;
}

module.exports = async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }

  try {
    const firebaseAdmin = getAdmin();
    const { pairId, senderId } = req.body || {};
    if (!pairId || !senderId) {
      return res.status(400).json({ error: "Missing pairId or senderId" });
    }

    const docRef = firebaseAdmin.firestore().collection("pairs").doc(pairId);
    const snap = await docRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: "Pair not found" });
    }

    const pair = snap.data();
    const now = Date.now();
    if (pair.lastPingAt && now - pair.lastPingAt < COOLDOWN_MS) {
      const waitSec = Math.ceil((COOLDOWN_MS - (now - pair.lastPingAt)) / 1000);
      return res.status(200).json({ sent: false, reason: `Cooldown active (${waitSec}s left)` });
    }

    let targetToken = null;

    if (pair.deviceAId === senderId) {
      targetToken = pair.deviceBToken;
    } else if (pair.deviceBId === senderId) {
      targetToken = pair.deviceAToken;
    } else {
      return res.status(403).json({ error: "Sender is not part of this pair" });
    }

    if (!targetToken) {
      return res.status(200).json({ sent: false, reason: "Partner not linked yet" });
    }

    await docRef.update({ lastPingAt: now });

    await firebaseAdmin.messaging().send({
      token: targetToken,
      data: {
        type: "missing_you",
        ts: String(now),
      },
      android: {
        priority: "high",
        ttl: 60 * 1000,
      },
    });

    return res.status(200).json({ sent: true });
  } catch (err) {
    return res.status(500).json({ error: err.message });
  }
};
