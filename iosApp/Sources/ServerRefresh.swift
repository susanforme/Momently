import BackgroundTasks
import Foundation
import Shared

/// iOS permits one pending app refresh. Each feature retains its own opt-in and due date.
final class ServerRefresh {
    static let shared = ServerRefresh()
    private let identifier = "app.momently.server-refresh"
    private var serverRevision = 0
    private var backupRevision = 0
    private var serverDue: Date?
    private var backupDue: Date?
    private var pending: Date?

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
        serverRevision += 1
        serverDue = enabled ? (serverDue ?? retryDate) : nil
        submit()
    }

    func scheduleBackup(_ plan: IosBackupPlan) {
        guard Thread.isMainThread else {
            DispatchQueue.main.async { self.scheduleBackup(plan) }
            return
        }
        backupRevision += 1
        backupDue = dueDate(plan)
        submit()
    }

    private var retryDate: Date { Date(timeIntervalSinceNow: 15 * 60) }

    private func dueDate(_ plan: IosBackupPlan) -> Date? {
        guard plan.nextMillis > 0 else { return nil }
        return Date(timeIntervalSince1970: Double(plan.nextMillis) / 1000)
    }

    private func submit() {
        guard let next = [serverDue, backupDue].compactMap({ $0 }).min() else {
            // Cold launch may have received a status for only one feature so far.
            guard serverRevision > 0 && backupRevision > 0 else { return }
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
            pending = nil
            return
        }
        guard next != pending else { return }
        let request = BGAppRefreshTaskRequest(identifier: identifier)
        request.earliestBeginDate = next
        do {
            try BGTaskScheduler.shared.submit(request)
            pending = next
        } catch {
            // Background App Refresh may be unavailable. Foreground work remains independent.
            pending = nil
        }
    }

    private func run(_ task: BGTask) {
        pending = nil
        let serversAtLaunch = serverRevision
        let backupAtLaunch = backupRevision
        let worker = IosSyncTask()
        task.expirationHandler = { worker.cancel() }
        worker.start { [self] in
            task.expirationHandler = nil
            // A newer foreground decision overrides the worker only for the affected feature.
            if serverRevision == serversAtLaunch {
                serverRevision += 1
                serverDue = worker.scheduled ? retryDate : nil
            }
            if backupRevision == backupAtLaunch {
                backupRevision += 1
                if let plan = worker.backup {
                    backupDue = dueDate(plan)
                } else {
                    backupDue = retryDate
                }
            }
            submit()
            task.setTaskCompleted(success: worker.success)
        }
    }
}
