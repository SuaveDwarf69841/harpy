package app.harpy.feature.clients

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.Client
import app.harpy.data.ContractKind
import app.harpy.feature.contracts.clausesOf
import app.harpy.feature.contracts.newContract
import app.harpy.feature.contracts.paperFor
import app.harpy.feature.invoices.paperFor
import app.harpy.feature.invoices.receiptPaper
import app.harpy.feature.music.LiveApp
import app.harpy.feature.search.SearchIndex
import app.harpy.feature.tax.incomeEntries
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Priya, who books for a business that has somebody else to pay the bills. */
private val PRIYA = Client(
    1, "Priya Nair", "0400 000 001", "priya@example.com", "1 Sample Street", greetingName = "Priya",
    businessName = "Perth Events Pty Ltd", abn = "10000000000", invoiceEmail = "accounts@example.com", invoiceAddress = "PO Box 1, Perth WA 6000",
)

@RunWith(RobolectricTestRunner::class)
class ClientBusinessTest {
    @get:Rule val compose = createComposeRule()

    private val today = 20_000L
    private val data = SampleData.create(today).let { sample -> sample.copy(clients = sample.clients.map { if (it.id == 1L) PRIYA else it }) }

    @Test fun invoicesAreMadeOutToTheBusiness() {
        val invoice = data.invoice(1)!!
        val billed = listOf("Perth Events Pty Ltd", "ABN 10 000 000 000", "Attention: Priya Nair", "PO Box 1, Perth WA 6000", "accounts@example.com")
        assertEquals(billed, data.paperFor(invoice).client)
        assertEquals(billed, data.receiptPaper(data.payments.first { it.invoiceId == 1L })!!.client)
        assertEquals("accounts@example.com", data.emailFor(invoice))
        assertEquals("the accountant sees who the invoice is made out to", setOf("Perth Events Pty Ltd"), data.incomeEntries().filter { it.invoice?.id == 1L }.map { it.payer }.toSet())
    }

    @Test fun quotesAndContractsGoToWhoeverBooked() {
        val contact = listOf("Perth Events Pty Ltd", "ABN 10 000 000 000", "Attention: Priya Nair", "1 Sample Street", "priya@example.com")
        val quote = data.invoice(5)!!.copy(clientId = 1)
        assertEquals(contact, data.paperFor(quote).client)
        assertEquals("priya@example.com", data.emailFor(quote))
        val contract = data.newContract(1, null, today)
        assertEquals(ContractKind.PERFORMANCE, contract.kind)
        assertEquals(contact, data.paperFor(contract).client)
        assertTrue("will play for Perth Events Pty Ltd" in clausesOf(contract.clauses).first().text)
    }

    @Test fun anythingLeftEmptyStaysAsItWas() {
        fun top(client: Client) = client.addressLines(forInvoice = true)
        val plain = Client(1, "Priya Nair", email = "priya@example.com", address = "1 Sample Street")
        assertEquals(listOf("Priya Nair", "1 Sample Street", "priya@example.com"), top(plain))
        assertEquals("a sole trader under their own name", listOf("Priya Nair", "ABN 10 000 000 000"), top(Client(1, "Priya Nair", abn = "10 000 000 000")))
        assertEquals("nobody to ask for, as it is the same name", listOf("Harbour View Events Pty Ltd"), top(Client(1, "Harbour view events ", businessName = "Harbour View Events Pty Ltd")))
        assertEquals(emptyList<String>(), null.addressLines())
        assertEquals(listOf("Priya Nair, Perth Events Pty Ltd", "Priya Nair"), listOf(PRIYA, plain).map { it.nameAndBusiness })
    }

    @Test fun onlyWholeWordsOfTheBusinessAreTheirName() {
        fun worksFor(name: String, business: String) = Client(1, name, businessName = business).worksFor
        assertEquals(listOf("Attention: Sam"), Client(1, "Sam", businessName = "Samson Events").addressLines().drop(1))
        assertEquals(listOf("Samson Events", "Sam’s Cafe"), listOf(worksFor("Sam", "Samson Events"), worksFor("Sam", "Sam’s Cafe")))
        assertEquals(listOf("", "", "", ""), listOf(worksFor("Sam", "Events by SAM"), worksFor("O'Brien", "O'Brien & Co"), worksFor("Harbour  View", "The Harbour-View Hotel"), worksFor(" ", "Samson Events")))
    }

    @Test fun searchFindsTheBusiness() {
        fun find(text: String) = data.clients.matching(text).map { it.id }
        assertEquals(listOf(1L), find("perth events"))
        assertEquals(listOf(1L, 3L), find("accounts@"))
        assertEquals(listOf(1L, 3L), find("10 000 000 000"))
        val found = SearchIndex(data, today).find("pty nair")
        assertEquals(listOf(1L) to listOf(1L), found.clients.map { it.id } to found.invoices.map { it.invoice.id })
    }

    @Test fun addingABusiness() {
        val live = LiveApp(compose, Routes.editClient(1))
        compose.onNodeWithText("Business name").assertDoesNotExist()
        compose.onNodeWithText("Add business").performScrollTo()
        compose.screenshot("client-business-none")
        compose.onNodeWithText("Add business").performClick()
        compose.onNodeWithText("Business name").performScrollTo().performTextInput("Perth Events Pty Ltd")
        compose.onNodeWithText("Invoices and contracts are made out to this, for the attention of Priya Nair").assertExists()
        compose.onNodeWithText("ABN").performScrollTo().performTextInput("10 000 000 001")
        compose.onNodeWithText("Check this ABN. It should have 11 digits.").assertExists()
        compose.onNodeWithText("Email for invoices").performScrollTo().performTextInput(" accounts@example.com ")
        compose.onNodeWithText("Address for invoices").performScrollTo().performTextInput("PO Box 1, Perth")
        compose.screenshot("client-business-form")
        compose.onNodeWithText("Save").performClick()
        val saved = live.until { it.client(1)!!.businessName.isNotEmpty() }.client(1)!!
        assertEquals(listOf("Perth Events Pty Ltd", "10 000 000 001", "accounts@example.com", "PO Box 1, Perth"), listOf(saved.businessName, saved.abn, saved.invoiceEmail, saved.invoiceAddress))
        assertEquals("priya@example.com", saved.email)
    }

    private fun sample() = SampleData.create().let { sample -> sample.copy(clients = sample.clients.map { if (it.id == 1L) PRIYA else it }) }

    @Test fun aClientWithABusiness() {
        compose.openHarpy(Routes.client(1), sample())
        compose.onNodeWithText("Address for invoices").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("10 000 000 000").assertExists()
        compose.screenshot("client-business")
    }

    @Test fun aClientWithABusinessDark() {
        compose.openHarpy(Routes.invoice(1), sample(), dark = true)
        compose.onNodeWithText("Attention: Priya Nair", substring = true).performScrollTo()
        compose.screenshot("invoice-business-dark")
    }

    @Test fun theListSaysWhoTheyWorkFor() {
        compose.openHarpy(Routes.CLIENTS, sample())
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Perth Events Pty Ltd", substring = true))
        compose.screenshot("clients-business")
    }

    @Test fun largeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.editClient(2))
        compose.onNodeWithText("Add business").performScrollTo()
        compose.screenshot("large-client-business-none")
        compose.onNodeWithText("Add business").performClick()
        compose.onNodeWithText("Email for invoices").performScrollTo()
        compose.screenshot("large-client-business")
    }
}
