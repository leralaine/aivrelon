import AVFoundation
import Darwin
import Foundation
import Speech

/// Records until a line arrives on stdin or 30 seconds pass, then recognizes the recording
/// in English and Russian and prints the version the recognizer is more confident about.
/// `VoiceCapture --file speech.aiff` recognizes an audio file instead of the microphone.
final class VoiceCapture {
    private struct Guess {
        let text: String
        let confidence: Double
    }

    private let locales = ["en-US", "ru-RU"]
    private let audioEngine = AVAudioEngine()
    private let lock = NSLock()
    private var buffers: [AVAudioPCMBuffer] = []
    private var recording = false
    private var stopping = false
    private var guesses: [Guess] = []
    private var problems: [String] = []
    private var task: SFSpeechRecognitionTask?

    func start() {
        SFSpeechRecognizer.requestAuthorization { status in
            guard status == .authorized else {
                self.fail("Speech recognition permission denied. Enable it in System Settings → Privacy & Security → Speech Recognition.")
            }
            if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "--file" {
                DispatchQueue.main.async { self.load(CommandLine.arguments[2]) }
                return
            }
            AVCaptureDevice.requestAccess(for: .audio) { granted in
                guard granted else {
                    self.fail("Microphone permission denied. Enable it in System Settings → Privacy & Security → Microphone.")
                }
                DispatchQueue.main.async { self.record() }
            }
        }
    }

    private func load(_ path: String) {
        do {
            let file = try AVAudioFile(forReading: URL(fileURLWithPath: path))
            guard let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length)) else {
                fail("Cannot read audio file.")
            }
            try file.read(into: buffer)
            buffers = [mono(buffer)]
            recognize(0)
        } catch {
            fail("Cannot read audio file: \(error.localizedDescription)")
        }
    }

    private func record() {
        let input = audioEngine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0, format.channelCount > 0 else { fail("No microphone input is available.") }
        input.installTap(onBus: 0, bufferSize: 4096, format: format) { buffer, _ in
            self.lock.lock()
            self.buffers.append(self.mono(buffer))
            self.lock.unlock()
        }
        do {
            audioEngine.prepare()
            try audioEngine.start()
        } catch {
            fail("Unable to start microphone: \(error.localizedDescription)")
        }
        recording = true
        DispatchQueue.global().async {
            _ = readLine()
            DispatchQueue.main.async { self.stop() }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { self.stop() }
    }

    /// Built-in Mac microphones deliver three channels, and the recognizer hears silence in those.
    private func mono(_ buffer: AVAudioPCMBuffer) -> AVAudioPCMBuffer {
        let channels = Int(buffer.format.channelCount)
        guard channels > 1, let source = buffer.floatChannelData,
              let format = AVAudioFormat(standardFormatWithSampleRate: buffer.format.sampleRate, channels: 1),
              let result = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: buffer.frameLength),
              let target = result.floatChannelData else { return buffer }
        result.frameLength = buffer.frameLength
        let step = buffer.stride
        for frame in 0..<Int(buffer.frameLength) {
            var sum: Float = 0
            for channel in 0..<channels { sum += source[channel][frame * step] }
            target[0][frame] = sum / Float(channels)
        }
        return result
    }

    private func stop() {
        guard recording, !stopping else { return }
        stopping = true
        audioEngine.inputNode.removeTap(onBus: 0)
        audioEngine.stop()
        recognize(0)
    }

    private func recognize(_ index: Int) {
        guard index < locales.count else { return finish() }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: locales[index])), recognizer.isAvailable else {
            problems.append("The \(locales[index]) recognizer is unavailable.")
            return recognize(index + 1)
        }
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        request.taskHint = .dictation
        request.addsPunctuation = true
        // Speech stays on this Mac whenever the language model is installed.
        request.requiresOnDeviceRecognition = recognizer.supportsOnDeviceRecognition

        var latest: SFTranscription?
        var done = false
        func next(_ problem: String?) {
            guard !done else { return }
            done = true
            if let latest, !latest.formattedString.isEmpty { guesses.append(guess(latest)) }
            else if let problem { problems.append("\(locales[index]): \(problem)") }
            task?.cancel()
            recognize(index + 1)
        }
        task = recognizer.recognitionTask(with: request) { result, error in
            DispatchQueue.main.async {
                guard !done else { return }
                if let result {
                    latest = result.bestTranscription
                    if result.isFinal { next(nil) }
                }
                if let error { next(error.localizedDescription) }
            }
        }
        lock.lock()
        let audio = buffers
        lock.unlock()
        audio.forEach(request.append)
        request.endAudio()
        DispatchQueue.main.asyncAfter(deadline: .now() + 20) { next("Recognition took too long.") }
    }

    private func guess(_ transcription: SFTranscription) -> Guess {
        let segments = transcription.segments
        let letters = segments.reduce(0) { $0 + $1.substring.count }
        let sum = segments.reduce(0.0) { $0 + Double($1.confidence) * Double($1.substring.count) }
        return Guess(text: transcription.formattedString, confidence: letters == 0 ? 0 : sum / Double(letters))
    }

    private func finish() {
        if CommandLine.arguments.count == 3 {
            guesses.forEach { fputs("\($0.confidence) \($0.text)\n", stderr) }
            problems.forEach { fputs($0 + "\n", stderr) }
        }
        let best = guesses.max { ($0.confidence, $0.text.count) < ($1.confidence, $1.text.count) }
        if let text = best?.text.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty {
            print(text)
            Darwin.exit(0)
        }
        // "No speech detected" from every language is silence, not a failure.
        if problems.contains(where: { !$0.lowercased().contains("no speech") }) { fail(problems.joined(separator: "\n")) }
        Darwin.exit(3)
    }

    private func fail(_ message: String) -> Never {
        fputs(message + "\n", stderr)
        Darwin.exit(2)
    }
}

let capture = VoiceCapture()
capture.start()
RunLoop.main.run()
