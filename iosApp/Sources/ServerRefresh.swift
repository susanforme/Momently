import BackgroundTasks
import Foundation
import Shared

/// One app-wide request. The shared worker checks the due time and lease of each account.
final class ServerRefresh {
    static let shared = ServerRefresh()
    private let identifier = "app.momently.server-refresh"
    private var revision = 0
    private var pending = false

    private init() {}

    func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            self.run(task)
        }
    }

    func schedule(_ enabled: Bool) {
        guard Thread.isMainThread else {
            DispatchQueue.main.async { self.schedule(enabled) }
            return
        }
        revision += 1
        if !enabled {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
            pending = false
            return
        }
        guard !pending else { return }
        let request = BGAppRefreshTaskRequest(identifier: identifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        do {
            try BGTaskScheduler.shared.submit(request)
            pending = true
        } catch {
            // Background App Refresh may be unavailable. Foreground sync remains independent.
            pending = false
        }
    }

    private func run(_ task: BGTask) {
        pending = false
        let startedAtRevision = revision
        let worker = IosSyncTask()
        task.expirationHandler = { worker.cancel() }
        worker.start { [self] in
            task.expirationHandler = nil
            // A more recent foreground settings change always takes precedence.
            if revision == startedAtRevision {
                schedule(worker.scheduled)
            }
            task.setTaskCompleted(success: worker.success)
        }
    }
}
