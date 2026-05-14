/********* GoogleSignInPlugin.swift - Converted from Objective-C *******/

import Cordova
import GoogleSignIn

@objc(GoogleSignInPlugin)
class GoogleSignInPlugin: CDVPlugin {

    var isSigningIn: Bool = false
    var callbackId: String?

    override func pluginInitialize() {
        NotificationCenter.default.addObserver(self,
            selector: #selector(handleOpenURLWithAppSourceAndAnnotation),
            name: NSNotification.Name(CDVPluginHandleOpenURLWithAppSourceAndAnnotationNotification),
            object: nil)
    }

    @objc func handleOpenURLWithAppSourceAndAnnotation(notification: NSNotification) {
        guard let options = notification.object as? [String: Any],
              let url = options["url"] as? URL else { return }

        let possibleReversedClientId = url.absoluteString.components(separatedBy: ":").first

        if possibleReversedClientId == getReversedClientId() && isSigningIn {
            isSigningIn = false
            GIDSignIn.sharedInstance.handle(url)
        }
    }

    @objc func signIn(_ command: CDVInvokedUrlCommand) {
        callbackId = command.callbackId
        guard let reversedClientId = getReversedClientId() else {
            let errorDetails: [String: Any] = ["status": "error", "message": "Could not find REVERSED_CLIENT_ID url scheme in app .plist"]
            sendPluginResult(status: .error, message: toJSONString(errorDetails), callbackId: callbackId)
            return
        }

        let clientId = reverseUrlScheme(reversedClientId)
        let config = GIDConfiguration(clientID: clientId)

        isSigningIn = true

        GIDSignIn.sharedInstance.signIn(with: config, presenting: viewController) { [weak self] user, error in
            guard let self = self else { return }

            if let error = error {
                let errorDetails: [String: Any] = ["status": "error", "message": error.localizedDescription]
                self.sendPluginResult(status: .error, message: self.toJSONString(errorDetails), callbackId: self.callbackId)
            } else if let user = user {
                let imageUrl = user.profile?.imageURL(withDimension: 120)
                let result: [String: Any] = [
                    "email": user.profile?.email ?? "",
                    "id": user.userID ?? "",
                    "id_token": user.authentication.idToken ?? "",
                    "display_name": user.profile?.name as Any? ?? NSNull(),
                    "given_name": user.profile?.givenName as Any? ?? NSNull(),
                    "family_name": user.profile?.familyName as Any? ?? NSNull(),
                    "photo_url": imageUrl?.absoluteString as Any? ?? NSNull()
                ]

                let response: [String: Any] = ["message": result, "status": "success"]
                self.sendPluginResult(status: .ok, message: self.toJSONString(response), callbackId: self.callbackId)
            }
        }
    }

    private func reverseUrlScheme(_ scheme: String) -> String {
        let originalArray = scheme.components(separatedBy: ".")
        let reversedArray = Array(originalArray.reversed())
        return reversedArray.joined(separator: ".")
    }

    private func getReversedClientId() -> String? {
        guard let urlTypes = Bundle.main.infoDictionary?["CFBundleURLTypes"] as? [[String: Any]] else { return nil }

        for dict in urlTypes {
            if dict["CFBundleURLName"] as? String == "REVERSED_CLIENT_ID" {
                if let urlSchemes = dict["CFBundleURLSchemes"] as? [String] {
                    return urlSchemes.first
                }
            }
        }
        return nil
    }

    @objc func signOut(_ command: CDVInvokedUrlCommand) {
        GIDSignIn.sharedInstance.signOut()
        let details: [String: Any] = ["status": "success", "message": "Logged out"]
        sendPluginResult(status: .ok, message: toJSONString(details), callbackId: command.callbackId)
    }

    @objc func disconnect(_ command: CDVInvokedUrlCommand) {
        GIDSignIn.sharedInstance.disconnect { error in
            if error == nil {
                let details: [String: Any] = ["status": "success", "message": "Disconnected"]
                self.sendPluginResult(status: .ok, message: self.toJSONString(details), callbackId: command.callbackId)
            } else {
                let details: [String: Any] = ["status": "error", "message": error?.localizedDescription ?? "Unknown error"]
                self.sendPluginResult(status: .error, message: self.toJSONString(details), callbackId: command.callbackId)
            }
        }
    }

    @objc func isSignedIn(_ command: CDVInvokedUrlCommand) {
        let isSignedIn = GIDSignIn.sharedInstance.currentUser != nil
        let details: [String: Any] = ["status": "success", "message": isSignedIn ? "true" : "false"]
        sendPluginResult(status: .ok, message: toJSONString(details), callbackId: command.callbackId)
    }

    private func sendPluginResult(status: CDVCommandStatus, message: String, callbackId: String?) {
        let pluginResult = CDVPluginResult(status: status, messageAs: message)
        self.commandDelegate.send(pluginResult, callbackId: callbackId)
    }

    private func toJSONString(_ dictionaryOrArray: Any) -> String {
        do {
            let jsonData = try JSONSerialization.data(withJSONObject: dictionaryOrArray, options: .prettyPrinted)
            return String(data: jsonData, encoding: .utf8) ?? "{}"
        } catch {
            print("JSON Error: \(error.localizedDescription)")
            return "{}"
        }
    }
}