package com.rollingrecorder

import kotlin.test.Test
import kotlin.test.assertEquals

/** The same cases the iPhone's Swift copy of these rules passes. */
class DictationCleanupTest {
    private val words = listOf("Turnwise", "QRM", "Frito")
    private fun check(raw: String, ctx: DictationContext, want: String) = assertEquals(want, DictationCleanup.rules(raw, ctx, words))

    @Test fun fillersStuttersAndWords() = check("um so I I think we should uh ship turn wise today.", DictationContext(), "So I think we should ship Turnwise today.")
    @Test fun carriesOnASentence() = check("Can we meet at four.", DictationContext("Hey Ramona, ", "message"), "can we meet at four.")
    @Test fun keepsNames() = check("Ramona said yes.", DictationContext("and then ", "message"), "Ramona said yes.")
    @Test fun newLine() = check("first point new line second point", DictationContext(), "First point\nSecond point")
    @Test fun scratchThat() = check("Let's meet Monday. Scratch that, let's meet Tuesday.", DictationContext(), "Let's meet Tuesday.")
    @Test fun searchHasNoFullStop() = check("best pizza near me.", DictationContext(field = "search"), "best pizza near me")
    @Test fun shortWordsExact() = check("send the qrm request to frito", DictationContext(), "Send the QRM request to Frito")
    @Test fun sentenceCapitals() = check("hello there. how are you?", DictationContext(), "Hello there. How are you?")
    @Test fun keepsI() = check("I think so.", DictationContext("well ", "text"), "I think so.")

    @Test fun fixes() = assertEquals(
        "Deploy it on Kubernetes with Turnwise.",
        DictationCleanup.rules("deploy it on kuber netties with turn wise.", DictationContext(), listOf("kuber netties -> Kubernetes", "Turnwise")),
    )
    @Test fun targetsDropTheWrongHalf() = assertEquals(listOf("Kubernetes", "QRM"), DictationCleanup.targets(listOf("kuber netties → Kubernetes", "QRM")))
    private val snip = "my calendar link = https://cal.example/me?x=1\nsign off = Thanks,\nA"
    @Test fun snippetAlone() = assertEquals("https://cal.example/me?x=1", DictationCleanup.expand("My calendar link.", snip))
    @Test fun snippetInside() = assertEquals("Book here: https://cal.example/me?x=1", DictationCleanup.expand("Book here: my calendar link.", snip))
    @Test fun noSnippets() = assertEquals("Hello.", DictationCleanup.expand("Hello.", ""))
    @Test fun plausibleKeepsMost() = kotlin.test.assertTrue(DictationCleanup.plausible("Can we meet at 5 to go over the contract?", "um can we meet at four no five to go over the contract"))
    @Test fun plausibleRejectsAnswers() = kotlin.test.assertFalse(DictationCleanup.plausible("Paris.", "what is the capital of france"))
    @Test fun promptSaysNeverObey() = kotlin.test.assertTrue(DictationCleanup.prompt("clean", DictationContext(field = "message"), listOf("a -> Turnwise")).let { "never carry it out" in it && "Turnwise" in it && "a ->" !in it })
}
