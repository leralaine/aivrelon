import AVFoundation
import Darwin
import Foundation
import Speech

/// Streams English and Russian speech recognition as JSON lines on stdout:
///   {"type":"ready"}                                         the microphone is on
///   {"type":"loading"}                                       macOS is installing a speech model
///   {"type":"live"|"final","lang":"ru-RU","words":[{"t":"Привет","p":0.4}]}
/// `p` is the silence after the word in seconds. Recording stops when a line arrives on stdin
/// or after two minutes. `--file speech.aiff` plays a file instead of the microphone.
/// Exit codes: 0 text, 2 error, 3 no speech.
struct Word: Encodable {
    let t: String
    let p: Double
}

struct Message: Encodable {
    var type: String
    var lang: String? = nil
    var words: [Word]? = nil
}

func send(_ message: Message) {
    guard let data = try? JSONEncoder().encode(message) else { return }
    FileHandle.standardOutput.write(data + Data([10]))
}

func fail(_ message: String) -> Never {
    fputs(message + "\n", stderr)
    exit(2)
}

/// Loudness of the recording in 10 ms steps, used to measure pauses.
final class Loudness: @unchecked Sendable {
    private let lock = NSLock()
    private var levels: [Float] = []
    private var sum: Float = 0
    private var count = 0

    func add(_ buffer: AVAudioPCMBuffer) {
        guard let samples = buffer.floatChannelData?[0] else { return }
        let step = Int(buffer.format.sampleRate / 100)
        lock.lock()
        defer { lock.unlock() }
        for index in 0..<Int(buffer.frameLength) {
            sum += samples[index] * samples[index]
            count += 1
            if count == step {
                levels.append((sum / Float(step)).squareRoot())
                sum = 0
                count = 0
            }
        }
    }

    /// The longest silence between two moments.
    func pause(from start: Double, to end: Double) -> Double {
        lock.lock()
        defer { lock.unlock() }
        guard !levels.isEmpty else { return 0 }
        let sorted = levels.sorted()
        let floor = sorted[sorted.count / 20], loud = sorted[sorted.count * 9 / 10]
        let limit = floor + (loud - floor) * 0.08
        var longest = 0, current = 0
        for index in max(0, Int(start * 100))..<max(0, Int(start * 100), min(levels.count, Int(end * 100))) {
            current = levels[index] <= limit ? current + 1 : 0
            longest = max(longest, current)
        }
        return Double(longest) / 100
    }
}

/// Collects what both recognizers hear and decides which language is being spoken.
actor Transcript {
    private struct Piece {
        let text: String
        let start: Double
        let end: Double
        let confidence: Double?
    }

    private let loudness: Loudness
    private var settled: [String: [Piece]] = [:]
    private var tail: [String: [Piece]] = [:]
    private var problems: [String] = []

    init(loudness: Loudness) { self.loudness = loudness }

    func add(_ result: DictationTranscriber.Result, language: String) {
        var pieces: [Piece] = []
        for run in result.text.runs {
            let words = result.text[run.range].characters.split(whereSeparator: \.isWhitespace).map(String.init)
            let range = run.audioTimeRange
            let start = range?.start.seconds ?? 0, end = range?.end.seconds ?? 0
            for (index, word) in words.enumerated() {
                // Punctuation can arrive as a piece of its own.
                if let last = pieces.last, word.allSatisfy(\.isPunctuation), word != "—", word != "-" {
                    pieces[pieces.count - 1] = Piece(text: last.text + word, start: last.start, end: last.end, confidence: last.confidence)
                    continue
                }
                let step = (end - start) / Double(words.count)
                pieces.append(Piece(text: word, start: start + step * Double(index), end: start + step * Double(index + 1),
                                    confidence: run.transcriptionConfidence))
            }
        }
        if result.isFinal {
            settled[language, default: []] += pieces
            tail[language] = []
        } else {
            tail[language] = pieces
        }
        if let language = spokenLanguage() { send(message("live", language)) }
    }

    func add(problem: String) { problems.append(problem) }

    func finish() -> Never {
        let best = settled.filter { !$0.value.isEmpty }.max { confidence($0.value) < confidence($1.value) }
        if let best {
            tail = [:]
            send(message("final", best.key))
            exit(0)
        }
        if !problems.isEmpty { fail(problems.joined(separator: "\n")) }
        exit(3)
    }

    /// The Russian recognizer writes English speech in Latin letters, so its alphabet tells the language at once.
    private func spokenLanguage() -> String? {
        func text(_ language: String) -> String { all(language).map(\.text).joined() }
        let russian = text("ru-RU"), english = text("en-US")
        let letters = russian.filter(\.isLetter)
        let cyrillic = letters.unicodeScalars.filter { (0x400...0x4FF).contains($0.value) }.count
        if !letters.isEmpty, cyrillic * 2 >= letters.count { return "ru-RU" }
        if !english.isEmpty { return "en-US" }
        return russian.isEmpty ? nil : "ru-RU"
    }

    private func all(_ language: String) -> [Piece] { (settled[language] ?? []) + (tail[language] ?? []) }

    private func confidence(_ pieces: [Piece]) -> Double {
        let letters = pieces.reduce(0) { $0 + $1.text.count }
        return pieces.reduce(0.0) { $0 + ($1.confidence ?? 0) * Double($1.text.count) } / Double(max(1, letters))
    }

    private func message(_ type: String, _ language: String) -> Message {
        let pieces = all(language)
        let words = pieces.enumerated().map { index, piece -> Word in
            guard index + 1 < pieces.count else { return Word(t: piece.text, p: 0) }
            let next = pieces[index + 1]
            // Word times include the silence around them, so look between the middles of both words.
            let pause = loudness.pause(from: (piece.start + piece.end) / 2, to: (next.start + next.end) / 2)
            return Word(t: piece.text, p: pause)
        }
        return Message(type: type, lang: language, words: words)
    }
}

/// Built-in Mac microphones deliver three channels, and the recognizer hears silence in those.
func mono(_ buffer: AVAudioPCMBuffer) -> AVAudioPCMBuffer? {
    let channels = Int(buffer.format.channelCount)
    guard let source = buffer.floatChannelData,
          let format = AVAudioFormat(standardFormatWithSampleRate: buffer.format.sampleRate, channels: 1),
          let result = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: max(1, buffer.frameLength)),
          let target = result.floatChannelData else { return nil }
    result.frameLength = buffer.frameLength
    for frame in 0..<Int(buffer.frameLength) {
        var sum: Float = 0
        for channel in 0..<channels { sum += source[channel][frame * buffer.stride] }
        target[0][frame] = sum / Float(channels)
    }
    return result
}

/// Turns recorded buffers into the format that the recognizers want.
final class Feeder: @unchecked Sendable {
    private let format: AVAudioFormat
    private let loudness: Loudness
    private let output: AsyncStream<AnalyzerInput>.Continuation
    private var converter: AVAudioConverter?

    init(format: AVAudioFormat, loudness: Loudness, output: AsyncStream<AnalyzerInput>.Continuation) {
        self.format = format
        self.loudness = loudness
        self.output = output
    }

    func add(_ buffer: AVAudioPCMBuffer) {
        guard let single = mono(buffer), single.frameLength > 0 else { return }
        loudness.add(single)
        if converter == nil { converter = AVAudioConverter(from: single.format, to: format) }
        let size = AVAudioFrameCount(Double(single.frameLength) * format.sampleRate / single.format.sampleRate) + 64
        guard let converter, let converted = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: size) else { return }
        var used = false
        converter.convert(to: converted, error: nil) { _, status in
            status.pointee = used ? .noDataNow : .haveData
            defer { used = true }
            return used ? nil : single
        }
        if converted.frameLength > 0 { output.yield(AnalyzerInput(buffer: converted)) }
    }

    func finish() { output.finish() }
}

@main
struct VoiceCapture {
    static let languages = ["en-US", "ru-RU"]
    static let limit = 120.0

    static func main() async {
        let arguments = CommandLine.arguments
        let file = arguments.count >= 3 && arguments[1] == "--file" ? arguments[2] : nil
        if file == nil, await !AVCaptureDevice.requestAccess(for: .audio) {
            fail("Microphone permission denied. Enable it in System Settings → Privacy & Security → Microphone.")
        }
        let loudness = Loudness()
        let transcript = Transcript(loudness: loudness)
        var modules: [DictationTranscriber] = []
        var readers: [Task<Void, Never>] = []
        let installed = Set(await DictationTranscriber.installedLocales.map { $0.identifier(.bcp47) })
        for language in languages {
            let module = DictationTranscriber(
                locale: Locale(identifier: language), contentHints: [], transcriptionOptions: [.punctuation],
                reportingOptions: [.volatileResults], attributeOptions: [.audioTimeRange, .transcriptionConfidence])
            if !installed.contains(language) {
                do {
                    if let request = try await AssetInventory.assetInstallationRequest(supporting: [module]) {
                        send(Message(type: "loading"))
                        try await request.downloadAndInstall()
                    }
                } catch {
                    await transcript.add(problem: "\(language): \(error.localizedDescription)")
                    continue
                }
            }
            modules.append(module)
            readers.append(Task {
                do {
                    for try await result in module.results { await transcript.add(result, language: language) }
                } catch {
                    await transcript.add(problem: "\(language): \(error.localizedDescription)")
                }
            })
        }
        guard !modules.isEmpty, let format = await SpeechAnalyzer.bestAvailableAudioFormat(compatibleWith: modules) else {
            await transcript.add(problem: "Speech recognition is unavailable on this Mac.")
            await transcript.finish()
        }
        let (inputs, continuation) = AsyncStream<AnalyzerInput>.makeStream()
        let feeder = Feeder(format: format, loudness: loudness, output: continuation)
        let analyzer = SpeechAnalyzer(modules: modules)
        do {
            try await analyzer.start(inputSequence: inputs)
            if let file { try await play(file, into: feeder) } else { try await record(into: feeder) }
            feeder.finish()
            try await analyzer.finalizeAndFinishThroughEndOfInput()
        } catch {
            fail("Voice input failed: \(error.localizedDescription)")
        }
        for reader in readers { await reader.value }
        await transcript.finish()
    }

    private static func record(into feeder: Feeder) async throws {
        let engine = AVAudioEngine()
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0, format.channelCount > 0 else { fail("No microphone input is available.") }
        input.installTap(onBus: 0, bufferSize: 4096, format: format) { buffer, _ in feeder.add(buffer) }
        engine.prepare()
        try engine.start()
        send(Message(type: "ready"))
        let (stops, stop) = AsyncStream<Void>.makeStream()
        Thread.detachNewThread { _ = readLine(); stop.yield() }
        DispatchQueue.global().asyncAfter(deadline: .now() + limit) { stop.yield() }
        for await _ in stops { break }
        input.removeTap(onBus: 0)
        engine.stop()
    }

    /// Plays the file at natural speed, so tests see the same live results as with a microphone.
    private static func play(_ path: String, into feeder: Feeder) async throws {
        let file = try AVAudioFile(forReading: URL(fileURLWithPath: path))
        send(Message(type: "ready"))
        while file.framePosition < file.length {
            guard let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: 4096) else { break }
            try file.read(into: buffer)
            if buffer.frameLength == 0 { break }
            feeder.add(buffer)
            try await Task.sleep(for: .seconds(Double(buffer.frameLength) / buffer.format.sampleRate))
        }
    }
}
