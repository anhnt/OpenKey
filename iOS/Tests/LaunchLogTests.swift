import XCTest

/// The launch log (D71, Shared/LaunchLog.swift + Keyboard/LaunchMark.m + Keyboard/LaunchRecorder.swift): a keyboard
/// process that iOS stops inside its own launch code must show up as one that stopped at its S line.
final class LaunchLogTests: XCTestCase {
    private var dir: URL!

    override func setUpWithError() throws {
        dir = FileManager.default.temporaryDirectory.appendingPathComponent("launchlog-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: dir)
        super.tearDown()
    }

    func testSummaryTellsHowEachProcessEnded() {
        let log = """
        2026-12-02 19:40:00 S pid=10 boot=900s
        2026-12-02 19:40:00 C pid=10 +150ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:40:01 O pid=10 +400ms n=1 fa=1 mem=30MB
        2026-12-02 19:40:09 X pid=10 n=1 mem=33MB peak=36MB
        2026-12-02 19:41:00 S pid=11 boot=960s
        2026-12-02 19:42:00 S pid=12 boot=1020s
        2026-12-02 19:42:00 C pid=12 +170ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:43:00 S pid=13 boot=1080s
        2026-12-02 19:43:00 C pid=13 +160ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:43:01 O pid=13 +390ms n=1 fa=1 mem=30MB
        2026-12-02 19:44:00 S pid=14 boot=1140s
        2026-12-02 19:44:00 C pid=14 +150ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:44:01 O pid=14 +380ms n=1 fa=1 mem=29MB
        """
        let s = LaunchLog.summary(log, isRunning: { $0 == 14 })
        XCTAssertEqual(s.openings, 3)
        XCTAssertEqual(s.diedAtLaunch, ["2026-12-02 19:41:00"])
        XCTAssertEqual(s.diedLoading, ["2026-12-02 19:42:00"])
        XCTAssertEqual(s.diedShown, ["2026-12-02 19:43:01"])   // its last line; pid 14 is still running: not judged
        XCTAssertEqual(s.failures, 3)
        XCTAssertEqual(LaunchLog.summary(log, isRunning: { _ in false }).diedShown.count, 2)
        XCTAssertEqual(LaunchLog.summary(""), LaunchLog.Summary())
    }

    /// Two keyboard processes can overlap: each line counts for its own pid, not for the last start.
    func testInterleavedProcessesKeepTheirOwnLines() {
        let log = """
        2026-12-02 19:40:00 S pid=10 boot=900s
        2026-12-02 19:40:00 S pid=11 boot=900s
        2026-12-02 19:40:00 C pid=10 +150ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:40:01 O pid=10 +400ms n=1 fa=1 mem=30MB
        2026-12-02 19:40:02 X pid=10 n=1 mem=33MB peak=36MB
        2026-12-02 19:40:03 C pid=11 +150ms v=1.0.6(70) ios=27.2.1
        2026-12-02 19:40:03 O pid=11 +400ms n=1 fa=1 mem=30MB
        2026-12-02 19:41:00 S pid=12 boot=960s
        """
        let s = LaunchLog.summary(log, isRunning: { $0 == 12 })
        XCTAssertEqual(s.openings, 2)
        XCTAssertEqual(s.diedAtLaunch, [])
        XCTAssertEqual(s.diedShown, ["2026-12-02 19:40:03"])   // pid 11: shown, never closed, and gone
        XCTAssertEqual(s.failures, 1)
    }

    /// A keyboard process that lived through hundreds of openings: its first files went out with the folder's limit,
    /// but its later lines still tell how it ended.
    func testAProcessWhoseStartWentOutStillCounts() {
        let log = """
        2026-12-02 19:40:00 O pid=10 +400ms n=301 fa=1 mem=30MB
        2026-12-02 19:40:09 X pid=10 n=301 mem=33MB peak=36MB
        2026-12-02 19:41:00 O pid=10 +400ms n=302 fa=1 mem=30MB
        """
        let s = LaunchLog.summary(log, isRunning: { _ in false })
        XCTAssertEqual(s.diedShown, ["2026-12-02 19:41:00"])
    }

    /// Daylight saving ends: the local clock goes back an hour while a keyboard is up. Its close still counts.
    func testAClockGoingBackDoesntReorderAProcess() {
        let log = """
        2026-11-01 01:59:58 S pid=10 boot=900s
        2026-11-01 01:59:58 C pid=10 +150ms v=1.0.6(70) ios=27.2.1
        2026-11-01 01:59:59 O pid=10 +400ms n=1 fa=1 mem=30MB
        2026-11-01 01:00:01 X pid=10 n=1 mem=33MB peak=36MB
        """
        let s = LaunchLog.summary(log, isRunning: { _ in false })
        XCTAssertEqual(s.openings, 1)
        XCTAssertEqual(s.failures, 0)

        // two stops, the second after the clock went back: the last stop is the second, though its time is smaller
        let stops = """
        2026-11-01 01:59:58 S pid=10 boot=900s
        2026-11-01 01:01:30 S pid=11 boot=990s
        2026-11-01 01:01:30 C pid=11 +150ms v=1.0.6(70) ios=27.2.1
        """
        XCTAssertEqual(LaunchLog.summary(stops, isRunning: { _ in false }).lastStop, "2026-11-01 01:01:30")
    }

    /// A pid comes back after a reboot: a process from another boot is gone, whatever has its pid now. Its file is
    /// taken and it's judged.
    func testAProcessFromAnotherBootIsGone() throws {
        let boot = VKBootTime(), mine = liveFile(getpid())
        let old = dir.appendingPathComponent("launch-log.txt.20261101-120000-\(boot - 86_400)-4244.live")
        try append("2026-11-01 12:00:00 S pid=4244 boot=10s bt=\(boot - 86_400)\n", to: old)
        try append("2026-12-02 19:40:00 S pid=1 boot=10s bt=\(boot)\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder, isAlive: { _ in true }))   // 4244 is someone's pid now
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path))
        let s = LaunchLog.summary(LaunchLog.read(folder), isRunning: { _ in true }, boot: boot)
        XCTAssertEqual(s.diedAtLaunch, ["2026-11-01 12:00:00"])   // pid 1 is this boot's and running: not judged
        XCTAssertTrue(LaunchLog.sameBoot(boot, boot + 3))           // the clock was set a little
    }

    /// LaunchMark.m's line, in the format the summary reads, in this process's own file.
    func testLaunchLineIsReadable() throws {
        let file = dir.appendingPathComponent("own.txt")
        VKWriteLaunchLine(file.path)
        let line = try String(contentsOf: file, encoding: .utf8)
        XCTAssertTrue(line.range(of: #"^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d S pid=\#(getpid()) boot=\d+s bt=\d+\n$"#, options: .regularExpression) != nil, line)
        XCTAssertEqual(LaunchLog.summary(line, isRunning: { _ in false }).diedAtLaunch.count, 1)
        XCTAssertEqual(LaunchLog.fileName, VK_LAUNCH_FILE)
        // the constructor ran when this process loaded the keyboard's code, into a file of this process's own
        XCTAssertGreaterThan(VKLaunchUptime(), 0)
        let live = try XCTUnwrap(LaunchRecorder.liveURL)
        XCTAssertEqual(live.deletingLastPathComponent().path, ProcessInfo.processInfo.environment["HOME"]! + "/Library/Caches")
        XCTAssertTrue(live.lastPathComponent.range(of: #"^launch-log\.txt\.\d{8}-\d{6}-\d+-\#(getpid())\.live$"#, options: .regularExpression) != nil)
        XCTAssertTrue(try String(contentsOf: live, encoding: .utf8).contains(" S pid=\(getpid()) "))
    }

    private func liveFile(_ pid: Int32, _ time: String = "20261202-194000") -> URL {
        dir.appendingPathComponent("launch-log.txt.\(time)-\(VKBootTime())-\(pid).live")
    }

    private func append(_ text: String, to url: URL) throws {
        if let h = try? FileHandle(forWritingTo: url) { try h.seekToEnd(); try h.write(contentsOf: Data(text.utf8)); try h.close() }
        else { try text.write(to: url, atomically: false, encoding: .utf8) }
    }

    private var folder: URL { dir.appendingPathComponent("group/launch-log") }

    func testMoveSendsEachBatchInOrderAndLeavesNothingBehind() throws {
        let mine = liveFile(getpid())
        try append("a S pid=1\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        try append("b C pid=1\n", to: mine)   // this process goes on writing: a new file
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        XCTAssertEqual(LaunchLog.read(folder), "a S pid=1\nb C pid=1\n")
        XCTAssertEqual(LaunchLog.files(in: folder).count, 2)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: dir.path), ["group"])   // nothing left behind
        XCTAssertFalse(LaunchRecorder.move(live: mine, to: folder))   // nothing new
    }

    /// Two keyboard processes at once: a move never takes the file of a process that is still running, so that
    /// process's later lines (its S line from LaunchMark.m, or C/O/X) can't land in a batch already sent. Once the
    /// process is gone, its file goes, all of it, once.
    func testAnotherProcesssFileStaysWhileItRuns() throws {
        let mine = liveFile(getpid()), other = liveFile(4242, "20261202-194001")
        var running: Set<Int32> = [4242]
        let alive: (Int32) -> Bool = { running.contains($0) }
        try append("2026-12-02 19:40:00 S pid=1\n", to: mine)
        // the other process opened its file (as LaunchMark.m does) and is between open and write during the move
        let fd = open(other.path, O_WRONLY | O_APPEND | O_CREAT, 0o600)
        XCTAssertGreaterThanOrEqual(fd, 0)
        XCTAssertEqual(write(fd, "2026-12-02 19:40:01 S pid=4242\n", 31), 31)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder, isAlive: alive))
        XCTAssertEqual(LaunchLog.read(folder), "2026-12-02 19:40:00 S pid=1\n")
        XCTAssertEqual(write(fd, "2026-12-02 19:40:02 C pid=4242\n", 31), 31)   // through the same descriptor, after
        close(fd)
        XCTAssertEqual(try String(contentsOf: other, encoding: .utf8), "2026-12-02 19:40:01 S pid=4242\n2026-12-02 19:40:02 C pid=4242\n")
        running = []
        try append("2026-12-02 19:41:00 O pid=1\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder, isAlive: alive))
        XCTAssertEqual(LaunchLog.read(folder), "2026-12-02 19:40:00 S pid=1\n2026-12-02 19:40:01 S pid=4242\n2026-12-02 19:40:02 C pid=4242\n2026-12-02 19:41:00 O pid=1\n")
        XCTAssertFalse(FileManager.default.fileExists(atPath: other.path))
        XCTAssertEqual(LaunchLog.summary(LaunchLog.read(folder), isRunning: { $0 == 1 }).diedLoading, ["2026-12-02 19:40:02"])
    }

    /// A move cut off after taking the lines, or after sending a batch but before deleting it: the next move sends that
    /// batch, once.
    func testAnInterruptedMoveIsSentOnceLater() throws {
        let mine = liveFile(getpid())
        let left = dir.appendingPathComponent("launch-log.txt.19700101-000000.000-10-00001.moving")
        try "a S pid=10\n".write(to: left, atomically: true, encoding: .utf8)   // taken, never sent
        try append("b S pid=11\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        XCTAssertEqual(LaunchLog.read(folder), "a S pid=10\nb S pid=11\n")

        try "a S pid=10\n".write(to: left, atomically: true, encoding: .utf8)   // sent, but the batch is still there
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        XCTAssertEqual(LaunchLog.read(folder), "a S pid=10\nb S pid=11\n")    // the same file again, not a copy
    }

    /// Without Full Access the app group can't be written: the batches wait, the newest ~64 KB of them, and go with
    /// the first opening that can write there.
    func testWithoutTheAppGroupTheLinesWait() throws {
        let mine = liveFile(getpid())
        let blocked = dir.appendingPathComponent("blocked")
        try Data().write(to: blocked)   // a file where the folder's parent should be: nothing can be written there
        let readOnly = blocked.appendingPathComponent("launch-log")
        try append("a S pid=1\n", to: mine)
        XCTAssertFalse(LaunchRecorder.move(live: mine, to: readOnly))
        XCTAssertFalse(LaunchRecorder.move(live: mine, to: nil))
        let line = "2026-12-02 19:40:00 S pid=10 boot=900s\n"
        for _ in 0..<5 {   // ~20 KB a batch
            try append(String(repeating: line, count: 500), to: mine)
            XCTAssertFalse(LaunchRecorder.move(live: mine, to: readOnly))
        }
        let waiting = try FileManager.default.contentsOfDirectory(atPath: dir.path).filter { $0.hasSuffix(".moving") }
        XCTAssertEqual(waiting.count, 3)   // 6 batches, the newest ~64 KB kept
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        XCTAssertEqual(LaunchLog.files(in: folder).count, 3)
        XCTAssertFalse(LaunchLog.read(folder).contains("a S pid=1"))   // the oldest went first
    }

    /// Build 70 wrote one file in each place: the keyboard sends its own first, and the app reads the app group's first.
    func testBuild70sFilesComeFirst() throws {
        let mine = liveFile(getpid())
        try "b S pid=2\n".write(to: dir.appendingPathComponent(LaunchLog.fileName), atomically: true, encoding: .utf8)
        try append("c S pid=3\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        try "a S pid=1\n".write(to: dir.appendingPathComponent("group/" + LaunchLog.fileName), atomically: true, encoding: .utf8)
        XCTAssertEqual(LaunchLog.read(folder), "a S pid=1\nb S pid=2\nc S pid=3\n")
    }

    /// Another process takes a running writer's file by mistake (the boot time jumped a minute or more): the writer
    /// opens its file by name for every line, so its next line starts a new file, and both arrive.
    func testAWriterWhoseFileWasTakenLosesNothing() throws {
        let mine = liveFile(getpid()), writer = liveFile(4245, "20261202-194001")
        try append("2026-12-02 19:40:00 S pid=1\n", to: mine)
        try append("2026-12-02 19:40:01 S pid=4245\n", to: writer)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder, isAlive: { _ in true }, boot: VKBootTime() + 120))
        XCTAssertFalse(FileManager.default.fileExists(atPath: writer.path))   // taken while its writer runs
        try append("2026-12-02 19:40:02 C pid=4245\n", to: writer)         // the writer's next line
        try append("2026-12-02 19:40:03 O pid=1\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder, isAlive: { $0 != 4245 }))
        XCTAssertEqual(LaunchLog.read(folder).split(separator: "\n").sorted(), [
            "2026-12-02 19:40:00 S pid=1", "2026-12-02 19:40:01 S pid=4245", "2026-12-02 19:40:02 C pid=4245",
            "2026-12-02 19:40:03 O pid=1"])
    }

    /// The clock is set back an hour between this process's show and its close: the close still comes after.
    func testAClockSetBackKeepsAProcesssBatchesInOrder() throws {
        let mine = liveFile(getpid())
        defer { LaunchRecorder.clock = { Date() } }
        let now = Date()
        LaunchRecorder.clock = { now.addingTimeInterval(3_600) }
        try append("2026-12-02 20:40:00 S pid=1\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        LaunchRecorder.clock = { now }
        try append("2026-12-02 19:40:05 X pid=1\n", to: mine)
        XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        XCTAssertEqual(LaunchLog.read(folder), "2026-12-02 20:40:00 S pid=1\n2026-12-02 19:40:05 X pid=1\n")
    }

    func testTheFolderKeepsTheNewestBatches() throws {
        let mine = liveFile(getpid())
        for i in 0..<(LaunchRecorder.keptFiles + 5) {
            try append("\(i) O pid=1\n", to: mine)
            XCTAssertTrue(LaunchRecorder.move(live: mine, to: folder))
        }
        let lines = LaunchLog.read(folder).split(separator: "\n")
        XCTAssertEqual(lines.count, LaunchRecorder.keptFiles)
        XCTAssertEqual(lines.first, "5 O pid=1")
    }
}
