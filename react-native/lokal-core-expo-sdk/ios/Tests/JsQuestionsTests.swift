import XCTest
@testable import LokalReactNativeCore

/// The same cases as Android's JsQuestionsTest, with a 0.2 s wait. iOS doesn't start JS itself, so there's no start
/// to count; instead, a question fails at once when JS isn't running to send it to.
final class JsQuestionsTests: XCTestCase {
  private var sent: [(key: String, callId: String, payload: [String: Any])] = []
  private var available: [Bool] = []
  private var questions: JsQuestions!

  private var made: [JsQuestions] = []

  override func setUp() {
    super.setUp()
    sent = []
    available = []
    questions = JsQuestions(key: "test.question", wait: 0.2, onJsFunction: { [unowned self] in available.append($0) },
                            emit: { [unowned self] key, callId, payload in sent.append((key, callId, payload)) })
    made = [questions]
  }

  override func tearDown() {
    made.forEach(JsQuestions.forget)
    made = []
    super.tearDown()
  }

  /// Asks, and waits for the question to finish.
  private func ask(_ payload: [String: Any] = [:], then act: () -> Void = {}) -> JsQuestions.Answer {
    let done = expectation(description: "answered")
    var answer: JsQuestions.Answer?
    questions.ask(payload: payload) { answer = $0; done.fulfill() }
    act()
    wait(for: [done], timeout: 2)
    return answer ?? .failure(JsAnswerError(message: "no answer"))
  }

  private func failure(_ answer: JsQuestions.Answer) -> String? {
    if case .failure(let error) = answer { return (error as? JsAnswerError)?.message }
    return nil
  }

  func testAQuestionWaitsForItsFunctionThenForItsAnswer() {
    let answer = ask(["who": "me"]) {
      XCTAssertTrue(sent.isEmpty, "Nothing is sent before JS sets its function")
      questions.setJsHasFunction(true)
      XCTAssertEqual(sent.count, 1)
      XCTAssertEqual(sent.first?.key, "test.question")
      XCTAssertEqual(sent.first?.payload["who"] as? String, "me")
      XCTAssertTrue(questions.resolve(sent[0].callId, ["token": "abc"]))
    }
    guard case .success(let data) = answer else { return XCTFail("Expected an answer, got \(answer)") }
    XCTAssertEqual(data?["token"] as? String, "abc")
    XCTAssertFalse(questions.resolve(sent[0].callId, nil), "A second answer is ignored")
  }

  func testNoFunctionFailsAfterTheWait() {
    XCTAssertEqual(failure(ask()), "Gave up waiting 0.2 s for JS to answer test.question questions.")
  }

  func testNoAnswerFailsAfterTheWait() {
    questions.setJsHasFunction(true)
    XCTAssertTrue(failure(ask())?.hasPrefix("Gave up waiting 0.2 s for JS to answer test.question question ") ?? false)
  }

  func testAJsFailureFailsTheQuestion() {
    questions.setJsHasFunction(true)
    let answer = ask { _ = questions.reject(sent[0].callId, "backend down") }
    XCTAssertEqual(failure(answer), "JS couldn't answer test.question: backend down")
  }

  func testJsGoingAwayFailsWhatItWasAskedAndWaitsForTheNextJs() {
    questions.setJsHasFunction(true)
    let dropped = ask { JsQuestions.jsGone() }
    XCTAssertEqual(failure(dropped), "JS went away before it answered test.question.")
    XCTAssertEqual(available, [true, true, true], "Made, set, then waiting for the next JS")
    XCTAssertTrue(failure(ask())?.hasPrefix("Gave up waiting") ?? false)
  }

  func testAQuestionFailsAtOnceWhenJsIsntRunningToHearIt() {
    let unheard = JsQuestions(key: "test.unheard", wait: 30, onJsFunction: { _ in },
                              emit: { key, _, _ in throw JsAnswerError(message: "JS isn't running, so it can't answer \(key).") })
    made.append(unheard)
    unheard.setJsHasFunction(true)
    let done = expectation(description: "failed")
    var answer: JsQuestions.Answer?
    unheard.ask(payload: [:]) { answer = $0; done.fulfill() }
    wait(for: [done], timeout: 1)
    XCTAssertEqual(answer.flatMap(failure), "JS isn't running, so it can't answer test.unheard.")
  }

  func testMakingTheQuestionsLetsTheSdkWaitForJsAndRemovingTheFunctionDoesNot() {
    XCTAssertEqual(available, [true], "Made before JS runs: JS may answer")
    questions.setJsHasFunction(false)
    XCTAssertEqual(available, [true, false])
  }

  /// The wait for the function ends when JS sets it; only the wait for the answer runs then.
  func testAnAnsweredQuestionLeavesNoWaitBehind() {
    let answer = ask(["who": "me"]) {
      questions.setJsHasFunction(true)
      XCTAssertTrue(questions.resolve(sent[0].callId, nil))
    }
    guard case .success(let data) = answer else { return XCTFail("Expected an answer, got \(answer)") }
    XCTAssertNil(data)
    // Past both waits: the question finished once, with its answer, and no timeout came after it.
    let past = expectation(description: "past the waits")
    DispatchQueue.global().asyncAfter(deadline: .now() + 0.5) { past.fulfill() }
    wait(for: [past], timeout: 2)
    XCTAssertFalse(questions.resolve(sent[0].callId, nil))
  }

  func testQuestionsAreFoundByKey() {
    XCTAssertTrue(JsQuestions.find("test.question") === questions)
    XCTAssertNil(JsQuestions.find("nobody.asks"))
  }

  /// A memory in a dictionary, as the app's defaults would keep it across launches.
  private var kept: [String: Bool] = [:]
  private var memory: JsFunctionMemory {
    JsFunctionMemory(recall: { [unowned self] in kept[$0] ?? false }, remember: { [unowned self] in kept[$0] = $1 })
  }

  private func question(_ key: String, optional: Bool, heard: @escaping (Bool) -> Void) -> JsQuestions {
    let made = JsQuestions(key: key, wait: 10, optional: optional, memory: memory, onJsFunction: heard, emit: { _, _, _ in })
    self.made.append(made)
    return made
  }

  func testAnOptionalQuestionJsNeverAnsweredIsNotWaitedFor() {
    var heard: [Bool] = []
    _ = question("test.optional", optional: true) { heard.append($0) }
    XCTAssertEqual(heard, [false], "Nothing kept: the app may have no function, so the SDK doesn't wait for one")
  }

  func testAnOptionalQuestionHearsWhatJsDidLast() {
    kept["test.optional"] = true
    var heard: [Bool] = []
    let optional = question("test.optional", optional: true) { heard.append($0) }
    XCTAssertEqual(heard, [true], "JS set its function last time")

    optional.setJsHasFunction(false)
    XCTAssertEqual(kept["test.optional"], false, "Kept for the next launch")
    JsQuestions.jsGone()
    XCTAssertEqual(heard, [true, false, false], "JS went away: what it did last, which is no function")

    optional.setJsHasFunction(true)
    XCTAssertEqual(kept["test.optional"], true)
    JsQuestions.jsGone()
    XCTAssertEqual(heard, [true, false, false, true, true])
  }

  func testARequiredQuestionKeepsNothingAndHearsTrueWhileJsMaySetItsFunction() {
    var heard: [Bool] = []
    let required = question("test.required", optional: false) { heard.append($0) }
    required.setJsHasFunction(false)
    JsQuestions.jsGone()
    XCTAssertEqual(heard, [true, false, true])
    XCTAssertTrue(kept.isEmpty, "A required question keeps nothing")
  }

  /// What the app's defaults keep is what the next launch's question hears.
  func testTheDefaultsKeepWhatJsDidForTheNextLaunch() throws {
    let suite = "lokal.core.reactnative.questions.tests.\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let memory = JsFunctionMemory.defaults(defaults)
    XCTAssertFalse(memory.recall("test.optional"), "Nothing kept yet")
    memory.remember("test.optional", true)
    XCTAssertTrue(JsFunctionMemory.defaults(try XCTUnwrap(UserDefaults(suiteName: suite))).recall("test.optional"))
    memory.remember("test.optional", false)
    XCTAssertFalse(memory.recall("test.optional"))
  }
}
