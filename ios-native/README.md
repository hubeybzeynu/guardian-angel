# FileLink for iPhone and iPad

SwiftUI, iOS 16 or newer. It uses the same server calls as the website and the Android app.

1. On a Mac: `brew install xcodegen && xcodegen generate`, then open `FileLink.xcodeproj` in Xcode.
2. Under Signing & Capabilities choose your Apple team. The bundle id is `app.filelink.ios`.
3. Connect the iPhone and press Run, or use Product, Archive for TestFlight and the App Store.

The workflow `ios-app` in the repository guardian-angel (branch `redesign`) builds it on every change and keeps pictures and an unsigned .ipa in the branch `ios-build`.
In test builds the arguments `-sample -page rooms|room|files|ai|pc|live|connect|many|terminal|plan|settings|plans` open a page with invented PCs.
