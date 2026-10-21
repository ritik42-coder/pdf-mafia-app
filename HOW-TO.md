# PDF Mafia – build the APK (very simple)

## PART A – Put the website files on Netlify (do this FIRST)
1. Unzip `pdf-mafia-website.zip`.
2. Upload ALL files inside it to your Netlify site (pdf-mafia), replacing the old ones
   (index.html, blacktowhiteppt.html, imageviewer.html are updated; viewer.html, native-bridge.js, _headers are new).
3. Open https://pdf-mafia.netlify.app/viewer.html in a browser – you should see "PDF Mafia Viewer".

## PART B – Build the APK on GitHub
1. Make a free account at github.com -> New repository -> name `pdf-mafia-app` -> Public -> Create.
2. Unzip `pdf-mafia-app.zip`. In the repo click "Add file -> Upload files" and drag everything from the
   unzipped folder (folders `assets`, `native`, `scripts`, `signing`, `www` and the files
   `package.json`, `capacitor.config.json`, `build-apk.yml`, `.gitignore`). Click "Commit changes".
3. Add the build recipe: "Add file -> Create new file". In the name box type exactly
   `.github/workflows/build-apk.yml` (typing the slashes makes the folders). Open `build-apk.yml`
   from the zip, copy ALL its text, paste it, click "Commit changes".
4. Click the "Actions" tab. If it asks, click "I understand my workflows, enable them".
   The build "Build PDF Mafia APK" starts by itself (about 6-10 minutes). Wait for the green tick.
5. Download: repo home page -> right side "Releases" -> latest -> `PDF-Mafia.apk`.
   (or Actions -> the run -> Artifacts -> PDF-Mafia-APK).
6. Install the APK on your phone (allow "Install unknown apps" when asked).

## Using it
* Open any PDF in Files/WhatsApp/Drive -> choose "PDF Mafia" -> the viewer opens -> tap Edit.
* Saved files go to Downloads. Tap "Open" in the green toast to see them.

## Updating later
Change website files on Netlify only. The app shows the new version on next open. Re-build the APK
only if you change the logo, name or the files in `native/`.
