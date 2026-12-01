const admin = require("firebase-admin");

if (!admin.apps.length) {
  const serviceAccount = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT);
  admin.initializeApp({
    credential: admin.credential.cert(serviceAccount),
  });
}

module.exports = async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }

  try {
    const { pairId, senderId } = req.body || {};
    if (!pairId || !senderId) {
      return res.status(400).json({ error: "Missing pairId or senderId" });
    }

    const snap = await admin.firestore().collection("pairs").doc(pairId).get();
    if (!snap.exists) {
      return res.status(404).json({ error: "Pair not found" });
    }

    const pair = snap.data();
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

    return res.status(200).json({ sent: true });
  } catch (err) {
    return res.status(500).json({ error: err.message });
  }
};
