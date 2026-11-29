import UIKit
import SwiftUI
import Shared

struct ComposeView: UIViewControllerRepresentable {
    @Binding var isDark: Bool

    func makeUIViewController(context: Self.Context) -> UIViewController {
        MainViewControllerKt.MainViewController { dark in
            DispatchQueue.main.async { self.isDark = dark }
        }
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Self.Context) {}
}

struct ContentView: View {
    @State private var isDark = false

    var body: some View {
        ComposeView(isDark: $isDark)
            .ignoresSafeArea()
            .preferredColorScheme(isDark ? .dark : .light)
    }
}
