import AVFoundation
import Darwin
import Foundation
import Speech

final class VoiceCapture: NSObject {
    private let audioEngine = AVAudioEngine()
    private let request = SFSpeechAudioBufferRecognitionRequest()
    private var task: SFSpeechRecognitionTask?
    private var latestText = ""
    private var finished = false
    private let lock = NSLock()

    func start() {
        request.shouldReportPartialResults = true
        request.taskHint = .dictation
        DispatchQueue.global().async { [weak self] in
            _ = readLine()
            self?.finish()
        }
        requestSpeechPermission()
    }

    private func requestSpeechPermission() {
        SFSpeechRecognizer.requestAuthorization { [weak self] status in
            guard status == .authorized else {
                self?.fail("Speech recognition permission denied. Enable it in System Settings → Privacy & Security → Speech Recognition.")
                return
            }
            AVCaptureDevice.requestAccess(for: .audio) { granted in
                guard granted else {
                    self?.fail("Microphone permission denied. Enable it in System Settings → Privacy & Security → Microphone.")
                    return
                }
                DispatchQueue.main.async { self?.beginRecording() }
            }
        }
    }

    private func beginRecording() {
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-US")), recognizer.isAvailable else {
            fail("English (US) speech recognizer is unavailable.")
            return
        }
        let input = audioEngine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0 else {
            fail("No microphone input is available.")
            return
        }
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            self?.request.append(buffer)
        }
        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            guard let self else { return }
            if let result {
                self.latestText = result.bestTranscription.formattedString
                if result.isFinal { self.finish() }
            }
            if let error, !self.isFinished() {
                self.fail("Speech recognition failed: \(error.localizedDescription)")
            }
        }
        do {
            audioEngine.prepare()
            try audioEngine.start()
            fputs("RECORDING\n", stderr)
            DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [weak self] in
                self?.finish()
            }
        } catch {
            fail("Unable to start microphone: \(error.localizedDescription)")
        }
    }

    private func isFinished() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return finished
    }

    private func finish() {
        lock.lock()
        if finished {
            lock.unlock()
            return
        }
        finished = true
        lock.unlock()
        audioEngine.stop()
        audioEngine.inputNode.removeTap(onBus: 0)
        request.endAudio()
        task?.cancel()
        let text = latestText.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty {
            fputs("NO_SPEECH\n", stderr)
            Darwin.exit(3)
        } else {
            print(text)
            Darwin.exit(0)
        }
    }

    private func fail(_ message: String) {
        lock.lock()
        if finished {
            lock.unlock()
            return
        }
        finished = true
        lock.unlock()
        audioEngine.stop()
        task?.cancel()
        fputs(message + "\n", stderr)
        Darwin.exit(2)
    }
}

let capture = VoiceCapture()
capture.start()
RunLoop.current.run()
