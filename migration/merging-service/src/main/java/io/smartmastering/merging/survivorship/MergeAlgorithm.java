package io.smartmastering.merging.survivorship;

import io.smartmastering.merging.model.PropertyDef;
import java.util.List;
import javax.xml.namespace.QName;
import org.w3c.dom.Element;

/**
 * A survivorship function: the Java counterpart of an XQuery or JavaScript function named by a
 * merging:algorithm element.
 */
@FunctionalInterface
public interface MergeAlgorithm {
  /**
   * @param propertyName name of the property being merged
   * @param properties one entry per source value, with its sources
   * @param propertySpec the merging:merge element for the property, or null
   * @return the surviving values with their sources
   */
  List<PropertyDef> merge(QName propertyName, List<PropertyDef> properties, Element propertySpec);
}
