package com.wirecheck;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.Instant;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

@Component
final class WireXml {
    static final String OUTBOUND_NAMESPACE = "urn:wirecheck:teaching:pacs.008";
    static final int MAX_BYTES = 32_768;
    private final Schema outbound = schema("pacs008");
    private final Schema status = schema("pacs002");
    private final Schema returns = schema("pacs004");

    String creditTransfer(Wire wire, Account debtor, Instant now) {
        WireRequest payment = wire.payment();
        StringWriter output = new StringWriter();
        try {
            XMLStreamWriter writer = XMLOutputFactory.newFactory().createXMLStreamWriter(output);
            writer.writeStartDocument("UTF-8", "1.0");
            writer.writeStartElement("Document");
            writer.writeDefaultNamespace(OUTBOUND_NAMESPACE);
            writer.writeStartElement("FIToFICstmrCdtTrf");
            writer.writeStartElement("GrpHdr");
            field(writer, "MsgId", wire.messageId());
            field(writer, "CreDtTm", now.toString());
            writer.writeEndElement();
            writer.writeStartElement("CdtTrfTxInf");
            field(writer, "EndToEndId", wire.endToEndId());
            field(writer, "UETR", wire.uetr());
            writer.writeStartElement("IntrBkSttlmAmt");
            writer.writeAttribute("Ccy", payment.currency());
            writer.writeCharacters(payment.amount().toPlainString());
            writer.writeEndElement();
            field(writer, "IntrBkSttlmDt", wire.valueDate().toString());
            party(writer, "Dbtr", debtor.holderName(), debtor.accountNumber());
            agent(writer, "DbtrAgt", debtor.institution(), debtor.transit(), null);
            party(writer, "Cdtr", payment.creditorName(),
                    payment.creditorIban() == null ? payment.creditorAccount() : payment.creditorIban());
            agent(writer, "CdtrAgt", payment.creditorInstitution(), payment.creditorTransit(), payment.creditorBic());
            field(writer, "Purpose", payment.purpose());
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndDocument();
            writer.close();
            String xml = output.toString();
            validate(xml, outbound);
            return xml;
        } catch (XMLStreamException | SAXException | IOException | ParserConfigurationException exception) {
            throw new IllegalStateException("Generated credit transfer failed its teaching schema.", exception);
        }
    }

    StatusReport statusReport(String xml) {
        Document doc = inbound(xml, status);
        return new StatusReport(text(doc, "OrgnlMsgId"), text(doc, "OrgnlEndToEndId"),
                text(doc, "TxSts").equals("ACSC") ? WireStatus.SETTLED : WireStatus.REJECTED);
    }

    ReturnReport returnReport(String xml) {
        Document doc = inbound(xml, returns);
        Element amount = element(doc, "RtrdIntrBkSttlmAmt");
        return new ReturnReport(text(doc, "OrgnlMsgId"), text(doc, "OrgnlEndToEndId"),
                new BigDecimal(amount.getTextContent().strip()), amount.getAttribute("Ccy"), text(doc, "ReturnReason"));
    }

    private Document inbound(String xml, Schema schema) {
        if (xml.isBlank() || xml.length() > MAX_BYTES) {
            throw WireProblem.invalid("INVALID_XML", null, "Provide an ISO teaching message within the size limit.");
        }
        try {
            return validate(xml, schema);
        } catch (SAXException | IOException | ParserConfigurationException exception) {
            throw WireProblem.invalid("INVALID_XML", null, "The XML does not match the expected teaching message.");
        }
    }

    private static Document validate(String xml, Schema schema)
            throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        Document document = builder.parse(new InputSource(new StringReader(xml)));
        var validator = schema.newValidator();
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        validator.validate(new DOMSource(document));
        return document;
    }

    private static Schema schema(String name) {
        try {
            SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newSchema(WireXml.class.getResource("/iso/" + name + ".xsd"));
        } catch (SAXException exception) {
            throw new IllegalStateException("Cannot load the " + name + " teaching schema.", exception);
        }
    }

    private static Element element(Document doc, String name) {
        return (Element) doc.getElementsByTagNameNS(doc.getDocumentElement().getNamespaceURI(), name).item(0);
    }

    private static String text(Document doc, String name) {
        return element(doc, name).getTextContent().strip();
    }

    private static void party(XMLStreamWriter writer, String tag, String name, String account) throws XMLStreamException {
        writer.writeStartElement(tag);
        field(writer, "Nm", name);
        field(writer, "Acct", account);
        writer.writeEndElement();
    }

    private static void agent(XMLStreamWriter writer, String tag, String institution, String transit, String bic)
            throws XMLStreamException {
        writer.writeStartElement(tag);
        if (bic == null) {
            field(writer, "Institution", institution);
            field(writer, "Transit", transit);
        } else {
            field(writer, "BICFI", bic);
        }
        writer.writeEndElement();
    }

    private static void field(XMLStreamWriter writer, String name, String value) throws XMLStreamException {
        writer.writeStartElement(name);
        writer.writeCharacters(value);
        writer.writeEndElement();
    }

    record StatusReport(String messageId, String endToEndId, WireStatus target) {}
    record ReturnReport(String messageId, String endToEndId, BigDecimal amount, String currency, String reason) {}
}
