import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** Generate a standalone-build manifest; leave the Gradle source manifest unchanged. */
public class PrepareManifest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("source destination");
        if (Files.exists(Path.of(args[1]))) throw new IllegalStateException("Output already exists");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var doc = factory.newDocumentBuilder().parse(args[0]);
        doc.getDocumentElement().setAttribute("package", "com.tubeblock.app");
        var transforms = TransformerFactory.newInstance();
        transforms.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        transforms.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        var transform = transforms.newTransformer();
        transform.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transform.transform(new DOMSource(doc), new StreamResult(args[1]));
    }
}
