# Daily Notes (Disguised Android App — 100% Free, No Card Needed)

A confidential two-person Android app disguised as a genuine **Daily Notes & Reminders** app.

## Setup Steps (100% Free Forever)

### 1. Add Your Unique Sound
Place your custom `.mp3` (or `.wav`) file (2–5 seconds recommended) at:
`app/src/main/res/raw/miss_you_chime.mp3`

### 2. Firebase (Spark Free Plan — No Card Needed)
1. In Firebase Console (`Notepad` project), make sure **Cloud Firestore** is created.
2. Download `google-services.json` (for package `com.dailynotes.reminder`) and place it at:
   `app/google-services.json`
3. Go to **Project settings → Service accounts → Generate new private key** and download the JSON key file (keep it private; you'll paste its contents into Vercel in the next step).

### 3. Deploy the Free Vercel Backend (No Card Needed)
1. Install Vercel CLI (or deploy `vercel-backend/` from GitHub at https://vercel.com):
   ```powershell
   npm install -g vercel
   cd vercel-backend
   vercel
   ```
2. In your **Vercel Dashboard → Project Settings → Environment Variables**, add:
   * **Name:** `FIREBASE_SERVICE_ACCOUNT`
   * **Value:** *(paste the entire contents of the Firebase Service Account JSON file you downloaded)*
3. Redeploy once (`vercel --prod`) so the environment variable is active.
4. Copy your Vercel URL (e.g., `https://daily-notes-ping.vercel.app`) and paste it into `VERCEL_PING_URL` in:
   `app/src/main/java/com/dailynotes/reminder/MainActivity.kt`

### 4. Build & Install APK
1. Open `daily-notes` in **Android Studio**.
2. Let Gradle sync, then run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Install the APK on both Android phones.
