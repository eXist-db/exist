xquery version "3.1";

(:
 : eXist-db Open Source Native XML Database
 : Copyright (C) 2001 The eXist-db Authors
 :
 : info@exist-db.org
 : http://www.exist-db.org
 :
 : This library is free software; you can redistribute it and/or
 : modify it under the terms of the GNU Lesser General Public
 : License as published by the Free Software Foundation; either
 : version 2.1 of the License, or (at your option) any later version.
 :
 : This library is distributed in the hope that it will be useful,
 : but WITHOUT ANY WARRANTY; without even the implied warranty of
 : MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 : Lesser General Public License for more details.
 :
 : You should have received a copy of the GNU Lesser General Public
 : License along with this library; if not, write to the Free Software
 : Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 :)

(:~
 : A typed range index and a range field give the answer that the query has without an index, for the values and keys
 : that the index did not read as XPath does: types derived from xs:integer and xs:string, integers written as
 : decimals, booleans written as digits or with spaces, floats, INF and NaN, keys past the range of a long, and years outside
 : four digits. Each query runs over the same data without an index, with a range index and with a range field; the
 : route tests check that the index answered.
 :)
module namespace tyv="http://exist-db.org/xquery/range/typed-values/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $tyv:COLLECTIONS := ("none", "range", "field");

declare variable $tyv:RANGE :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="tyvbyte" type="xs:byte"/>
                <create qname="tyvint" type="xs:int"/>
                <create qname="tyvunsignedint" type="xs:unsignedInt"/>
                <create qname="tyvinteger" type="xs:integer"/>
                <create qname="tyvboolean" type="xs:boolean"/>
                <create qname="tyvdouble" type="xs:double"/>
                <create qname="tyvfloat" type="xs:float"/>
                <create qname="tyvdecimal" type="xs:decimal"/>
                <create qname="tyvdatetime" type="xs:dateTime"/>
                <create qname="tyvtoken" type="xs:token"/>
                <create qname="tyvlong" type="xs:long"/>
                <create qname="tyvfloatprecision" type="xs:float"/>
                <create qname="tyvcasedouble" type="xs:double" case="no"/>
                <create qname="tyvcasedatetime" type="xs:dateTime" case="no"/>
                <create qname="tyvcaseboolean" type="xs:boolean" case="no"/>
                <create qname="tyvzerointeger" type="xs:integer"/>
                <create qname="tyvzerodouble" type="xs:double"/>
                <create qname="tyvconvertedinteger" type="xs:integer" converter="org.exist.indexing.range.conversion.LongTextConverter"/>
                <create qname="tyvconvertedfloat" type="xs:float" converter="org.exist.indexing.range.conversion.FloatTextConverter"/>
            </range>
        </index>
    </collection>;

declare variable $tyv:FIELD :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="tyve">
                    <field name="tyvfbyte" match="tyvbyte" type="xs:byte"/>
                    <field name="tyvfint" match="tyvint" type="xs:int"/>
                    <field name="tyvfunsignedint" match="tyvunsignedint" type="xs:unsignedInt"/>
                    <field name="tyvfinteger" match="tyvinteger" type="xs:integer"/>
                    <field name="tyvfboolean" match="tyvboolean" type="xs:boolean"/>
                    <field name="tyvfdouble" match="tyvdouble" type="xs:double"/>
                    <field name="tyvffloat" match="tyvfloat" type="xs:float"/>
                    <field name="tyvfdecimal" match="tyvdecimal" type="xs:decimal"/>
                    <field name="tyvfdatetime" match="tyvdatetime" type="xs:dateTime"/>
                    <field name="tyvftoken" match="tyvtoken" type="xs:token"/>
                    <field name="tyvflong" match="tyvlong" type="xs:long"/>
                    <field name="tyvffloatprecision" match="tyvfloatprecision" type="xs:float"/>
                    <field name="tyvfcasedouble" match="tyvcasedouble" type="xs:double" case="no"/>
                    <field name="tyvfcasedatetime" match="tyvcasedatetime" type="xs:dateTime" case="no"/>
                    <field name="tyvfcaseboolean" match="tyvcaseboolean" type="xs:boolean" case="no"/>
                    <field name="tyvfzerointeger" match="tyvzerointeger" type="xs:integer"/>
                    <field name="tyvfzerodouble" match="tyvzerodouble" type="xs:double"/>
                    <field name="tyvfconvertedinteger" match="tyvconvertedinteger" type="xs:integer" converter="org.exist.indexing.range.conversion.LongTextConverter"/>
                    <field name="tyvfconvertedfloat" match="tyvconvertedfloat" type="xs:float" converter="org.exist.indexing.range.conversion.FloatTextConverter"/>
                </create>
            </range>
        </index>
    </collection>;

declare variable $tyv:XML :=
    <tyvroot>{
        <tyve tyvid="1"><tyvbyte>5</tyvbyte></tyve>, <tyve tyvid="2"><tyvbyte>05</tyvbyte></tyve>, <tyve tyvid="3"><tyvbyte> 5 </tyvbyte></tyve>, <tyve tyvid="4"><tyvbyte>-1</tyvbyte></tyve>, <tyve tyvid="5"><tyvbyte>100</tyvbyte></tyve>, <tyve tyvid="6"><tyvbyte>200</tyvbyte></tyve>,
        <tyve tyvid="1"><tyvint>1</tyvint></tyve>, <tyve tyvid="2"><tyvint>3000000000</tyvint></tyve>,
        <tyve tyvid="1"><tyvunsignedint>1</tyvunsignedint></tyve>, <tyve tyvid="2"><tyvunsignedint>3000000000</tyvunsignedint></tyve>,
        <tyve tyvid="1"><tyvinteger>5</tyvinteger></tyve>, <tyve tyvid="2"><tyvinteger> 5 </tyvinteger></tyve>,
        <tyve tyvid="1"><tyvboolean>true</tyvboolean></tyve>, <tyve tyvid="2"><tyvboolean>false</tyvboolean></tyve>, <tyve tyvid="3"><tyvboolean>1</tyvboolean></tyve>, <tyve tyvid="4"><tyvboolean>0</tyvboolean></tyve>, <tyve tyvid="5"><tyvboolean> true </tyvboolean></tyve>,
        <tyve tyvid="1"><tyvdouble>INF</tyvdouble></tyve>, <tyve tyvid="2"><tyvdouble>-INF</tyvdouble></tyve>, <tyve tyvid="3"><tyvdouble>1.5</tyvdouble></tyve>, <tyve tyvid="4"><tyvdouble> 2.5 </tyvdouble></tyve>, <tyve tyvid="5"><tyvdouble>NaN</tyvdouble></tyve>,
        <tyve tyvid="1"><tyvfloat>INF</tyvfloat></tyve>, <tyve tyvid="2"><tyvfloat>-INF</tyvfloat></tyve>, <tyve tyvid="3"><tyvfloat>1.5</tyvfloat></tyve>, <tyve tyvid="4"><tyvfloat> 2.5 </tyvfloat></tyve>, <tyve tyvid="5"><tyvfloat>NaN</tyvfloat></tyve>,
        <tyve tyvid="1"><tyvdecimal>INF</tyvdecimal></tyve>, <tyve tyvid="2"><tyvdecimal>1e2</tyvdecimal></tyve>, <tyve tyvid="3"><tyvdecimal>1.5</tyvdecimal></tyve>,
        <tyve tyvid="1"><tyvdatetime>2020-01-01T00:00:00</tyvdatetime></tyve>, <tyve tyvid="2"><tyvdatetime>10000-01-01T00:00:00</tyvdatetime></tyve>, <tyve tyvid="3"><tyvdatetime>-0001-06-15T00:00:00</tyvdatetime></tyve>, <tyve tyvid="4"><tyvdatetime>1000-01-01T00:00:00</tyvdatetime></tyve>, <tyve tyvid="5"><tyvdatetime>-0002-01-01T00:00:00</tyvdatetime></tyve>,
        <tyve tyvid="1"><tyvtoken>abc</tyvtoken></tyve>, <tyve tyvid="2"><tyvtoken> abc </tyvtoken></tyve>, <tyve tyvid="3"><tyvtoken>a b</tyvtoken></tyve>,
        <tyve tyvid="1"><tyvlong>5</tyvlong></tyve>, <tyve tyvid="2"><tyvlong>5.0</tyvlong></tyve>, <tyve tyvid="3"><tyvlong>5.5</tyvlong></tyve>, <tyve tyvid="4"><tyvlong>1e2</tyvlong></tyve>, <tyve tyvid="5"><tyvlong>1</tyvlong></tyve>, <tyve tyvid="6"><tyvlong>INF</tyvlong></tyve>,
        <tyve tyvid="1"><tyvfloatprecision>0.1</tyvfloatprecision></tyve>, <tyve tyvid="2"><tyvfloatprecision>16777216</tyvfloatprecision></tyve>, <tyve tyvid="3"><tyvfloatprecision>16777217</tyvfloatprecision></tyve>, <tyve tyvid="4"><tyvfloatprecision>1e39</tyvfloatprecision></tyve>, <tyve tyvid="5"><tyvfloatprecision>1.5</tyvfloatprecision></tyve>,
        <tyve tyvid="1"><tyvcasedouble>INF</tyvcasedouble></tyve>, <tyve tyvid="2"><tyvcasedouble>2</tyvcasedouble></tyve>,
        <tyve tyvid="1"><tyvcasedatetime>2020-01-01T00:00:00Z</tyvcasedatetime></tyve>,
        <tyve tyvid="1"><tyvcaseboolean>TRUE</tyvcaseboolean></tyve>, <tyve tyvid="2"><tyvcaseboolean>true</tyvcaseboolean></tyve>,
        <tyve tyvid="1"><tyvzerointeger>-0</tyvzerointeger></tyve>, <tyve tyvid="2"><tyvzerointeger>0</tyvzerointeger></tyve>, <tyve tyvid="3"><tyvzerointeger>7</tyvzerointeger></tyve>,
        <tyve tyvid="1"><tyvzerodouble>-0</tyvzerodouble></tyve>, <tyve tyvid="2"><tyvzerodouble>0</tyvzerodouble></tyve>, <tyve tyvid="3"><tyvzerodouble>7</tyvzerodouble></tyve>,
        <tyve tyvid="1"><tyvconvertedinteger>5</tyvconvertedinteger></tyve>, <tyve tyvid="2"><tyvconvertedinteger>7</tyvconvertedinteger></tyve>,
        <tyve tyvid="1"><tyvconvertedfloat>1.5</tyvconvertedfloat></tyve>, <tyve tyvid="2"><tyvconvertedfloat>2.5</tyvconvertedfloat></tyve>
    }</tyvroot>;

declare
    %test:setUp
function tyv:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    for $c in $tyv:COLLECTIONS
    let $name := "tyv-" || $c
    return (
        xmldb:create-collection("/db", $name),
        if ($c = "none") then () else (
            xmldb:create-collection("/db/system/config/db", $name),
            xmldb:store("/db/system/config/db/" || $name, "collection.xconf", if ($c = "range") then $tyv:RANGE else $tyv:FIELD)
        ),
        xmldb:store("/db/" || $name, "items.xml", $tyv:XML)
    )
};

declare
    %test:tearDown
function tyv:tearDown() {
    for $c in $tyv:COLLECTIONS
    return (
        xmldb:remove("/db/tyv-" || $c),
        if ($c = "none") then () else xmldb:remove("/db/system/config/db/tyv-" || $c)
    )
};

declare
    %test:args("none") %test:assertEquals("1 2 3")
    %test:args("range") %test:assertEquals("1 2 3")
    %test:args("field") %test:assertEquals("1 2 3")
function tyv:byte-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvbyte = 5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("4")
    %test:args("range") %test:assertEquals("4")
    %test:args("field") %test:assertEquals("4")
function tyv:byte-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvbyte < 5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("6")
    %test:args("range") %test:assertEquals("6")
    %test:args("field") %test:assertEquals("6")
function tyv:byte-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvbyte > 100]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:int-equal-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvint = 3000000000]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:int-above-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvint > 2147483648]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:int-below-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvint < 3000000000]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:unsignedint-equal-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvunsignedint = 3000000000]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:unsignedint-above-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvunsignedint > 2147483648]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:unsignedint-below-large($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvunsignedint < 3000000000]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2")
    %test:args("range") %test:assertEquals("1 2")
    %test:args("field") %test:assertEquals("1 2")
function tyv:integer-spaces($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvinteger = 5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:integer-above-the-largest-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvinteger > 9223372036854775807]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:integer-below-the-smallest-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvinteger < -9223372036854775808]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 3 5")
    %test:args("range") %test:assertEquals("1 3 5")
    %test:args("field") %test:assertEquals("1 3 5")
function tyv:boolean-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvboolean = true()]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2 4")
    %test:args("range") %test:assertEquals("2 4")
    %test:args("field") %test:assertEquals("2 4")
function tyv:boolean-not-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvboolean != true()]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2 4")
    %test:args("range") %test:assertEquals("2 4")
    %test:args("field") %test:assertEquals("2 4")
function tyv:boolean-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvboolean < true()]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:boolean-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvboolean > true()]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:boolean-string-key($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvboolean = 'true']/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 3 4")
    %test:args("range") %test:assertEquals("1 3 4")
    %test:args("field") %test:assertEquals("1 3 4")
function tyv:double-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble > 0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:double-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble < 0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 4 5")
    %test:args("range") %test:assertEquals("1 2 4 5")
    %test:args("field") %test:assertEquals("1 2 4 5")
function tyv:double-not-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble != 1.5e0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 3 4")
    %test:args("range") %test:assertEquals("1 3 4")
    %test:args("field") %test:assertEquals("1 3 4")
function tyv:float-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat > 0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:float-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat < 0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 4 5")
    %test:args("range") %test:assertEquals("1 2 4 5")
    %test:args("field") %test:assertEquals("1 2 4 5")
function tyv:float-not-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat != xs:float(1.5)]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-above-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble > xs:double('INF')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-below-minus-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble < xs:double('-INF')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-above-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat > xs:float('INF')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-below-minus-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat < xs:float('-INF')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 3")
    %test:args("range") %test:assertEquals("1 2 3")
    %test:args("field") %test:assertEquals("1 2 3")
function tyv:decimal-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdecimal > 1]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:datetime-above($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdatetime > xs:dateTime('2020-01-01T00:00:00')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3 4 5")
    %test:args("range") %test:assertEquals("3 4 5")
    %test:args("field") %test:assertEquals("3 4 5")
function tyv:datetime-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdatetime < xs:dateTime('2020-01-01T00:00:00')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:datetime-equal-five-digits($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdatetime = xs:dateTime('10000-01-01T00:00:00')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3 5")
    %test:args("range") %test:assertEquals("3 5")
    %test:args("field") %test:assertEquals("3 5")
function tyv:datetime-below-year-one($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdatetime < xs:dateTime('0001-01-01T00:00:00')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("5")
    %test:args("range") %test:assertEquals("5")
    %test:args("field") %test:assertEquals("5")
function tyv:datetime-between-negative-years($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdatetime < xs:dateTime('-0001-01-01T00:00:00')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:token-equal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvtoken = 'abc']/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2")
    %test:args("range") %test:assertEquals("2")
    %test:args("field") %test:assertEquals("2")
function tyv:token-equal-with-spaces($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvtoken = ' abc ']/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3")
    %test:args("range") %test:assertEquals("3")
    %test:args("field") %test:assertEquals("3")
function tyv:token-key-outside-the-type($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvtoken = 'a b']/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("2 3")
    %test:args("range") %test:assertEquals("2 3")
    %test:args("field") %test:assertEquals("2 3")
function tyv:token-below($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvtoken < 'abc']/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2")
    %test:args("range") %test:assertEquals("1 2")
    %test:args("field") %test:assertEquals("1 2")
function tyv:long-equal-written-as-a-decimal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong = 5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3 4 6")
    %test:args("range") %test:assertEquals("3 4 6")
    %test:args("field") %test:assertEquals("3 4 6")
function tyv:long-above-fraction-and-exponent($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong > 5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 4")
    %test:args("range") %test:assertEquals("1 2 4")
    %test:args("field") %test:assertEquals("1 2 4")
function tyv:long-set-of-keys($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong = (5, 100)]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 5")
    %test:args("range") %test:assertEquals("1 2 5")
    %test:args("field") %test:assertEquals("1 2 5")
function tyv:long-below-a-decimal-key($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong < 5.5]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 3 4 5")
    %test:args("range") %test:assertEquals("1 2 3 4 5")
    %test:args("field") %test:assertEquals("1 2 3 4 5")
function tyv:long-below-a-key-past-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong < 9223372036854775808]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:long-equal-a-key-past-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong = 18446744073709551617]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("6")
    %test:args("range") %test:assertEquals("6")
    %test:args("field") %test:assertEquals("6")
function tyv:long-above-a-key-past-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvlong > 18446744073709551617]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:int-equal-a-key-past-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvint = 18446744073709551617]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2")
    %test:args("range") %test:assertEquals("1 2")
    %test:args("field") %test:assertEquals("1 2")
function tyv:int-below-a-key-past-long($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvint < 18446744073709551617]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-equal-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble = xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-below-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble < xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-up-to-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble <= xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-from-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble >= xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:double-above-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble > xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 3 4 5")
    %test:args("range") %test:assertEquals("1 2 3 4 5")
    %test:args("field") %test:assertEquals("1 2 3 4 5")
function tyv:double-not-equal-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble != xs:double('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3")
    %test:args("range") %test:assertEquals("3")
    %test:args("field") %test:assertEquals("3")
function tyv:double-equal-nan-or-a-number($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvdouble = (xs:double('NaN'), xs:double('1.5'))]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-equal-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat = xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-below-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat < xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-up-to-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat <= xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-from-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat >= xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-above-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat > xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 3 4 5")
    %test:args("range") %test:assertEquals("1 2 3 4 5")
    %test:args("field") %test:assertEquals("1 2 3 4 5")
function tyv:float-not-equal-nan($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat != xs:float('NaN')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3")
    %test:args("range") %test:assertEquals("3")
    %test:args("field") %test:assertEquals("3")
function tyv:float-equal-nan-or-a-number($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloat = (xs:float('NaN'), xs:float('1.5'))]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:float-precision-equal-a-decimal($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision = 0.1]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("")
    %test:args("range") %test:assertEquals("")
    %test:args("field") %test:assertEquals("")
function tyv:float-precision-equal-a-float-key($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision = xs:float('0.1')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3")
    %test:args("range") %test:assertEquals("3")
    %test:args("field") %test:assertEquals("3")
function tyv:float-precision-equal-a-large-integer($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision = 16777217]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("3 4")
    %test:args("range") %test:assertEquals("3 4")
    %test:args("field") %test:assertEquals("3 4")
function tyv:float-precision-above-a-large-integer($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision > 16777216]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("4")
    %test:args("range") %test:assertEquals("4")
    %test:args("field") %test:assertEquals("4")
function tyv:float-precision-equal-past-the-largest-float($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision = 1e39]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2 3 4 5")
    %test:args("range") %test:assertEquals("1 2 3 4 5")
    %test:args("field") %test:assertEquals("1 2 3 4 5")
function tyv:float-precision-below-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision < xs:float('INF')]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 3")
    %test:args("range") %test:assertEquals("1 3")
    %test:args("field") %test:assertEquals("1 3")
function tyv:float-precision-set-of-keys($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvfloatprecision = (0.1, 16777217)]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1 2")
    %test:args("range") %test:assertEquals("1 2")
    %test:args("field") %test:assertEquals("1 2")
function tyv:case-insensitive-double-reads-infinity($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvcasedouble > 0]/@tyvid, " ")
};

declare
    %test:args("none") %test:assertEquals("1")
    %test:args("range") %test:assertEquals("1")
    %test:args("field") %test:assertEquals("1")
function tyv:case-insensitive-datetime-is-read($c as xs:string) {
    string-join(collection("/db/tyv-" || $c)//tyve[tyvcasedatetime > xs:dateTime('2000-01-01T00:00:00Z')]/@tyvid, " ")
};

(: the keys that the index lists :)

declare
    %test:assertEquals("5:integer", "7:integer")
function tyv:lists-keys-of-a-converted-integer-index() {
    util:index-keys(collection("/db/tyv-range")//tyvconvertedinteger, (), function($k, $n) { string($k) || ":" || (if ($k instance of xs:integer) then "integer" else "double") }, (), "range-index")
};

declare
    %test:assertEquals("1.5", "2.5")
function tyv:lists-keys-of-a-converted-float-index() {
    util:index-keys(collection("/db/tyv-range")//tyvconvertedfloat, (), function($k, $n) { string($k) }, (), "range-index")
};

declare
    %test:assertEquals("3")
function tyv:lists-no-nan-from-a-start-value() {
    count(util:index-keys(collection("/db/tyv-range")//tyvdouble, "0", function($k, $n) { $k }, (), "range-index"))
};

declare
    %test:assertEquals("3")
function tyv:lists-keys-of-a-text-field-without-a-maximum() {
    count(collection("/db/tyv-field")/range:index-keys-for-field("tyvftoken", function($k, $n) { $k }, ()))
};

declare
    %test:assertEquals("0.1:double", "1.5:double", "1.6777216E7:double", "1.6777217E7:double", "1.0E39:double")
function tyv:lists-float-keys-as-doubles() {
    util:index-keys(collection("/db/tyv-range")//tyvfloatprecision, (), function($k, $n) { string($k) || ":" || (if ($k instance of xs:integer) then "integer" else "double") }, (), "range-index")
};

declare
    %test:assertEquals("1:integer", "5:integer", "5.5:double", "100:integer", "INF:double")
function tyv:lists-integer-keys-of-a-name() {
    util:index-keys(collection("/db/tyv-range")//tyvlong, (), function($k, $n) { string($k) || ":" || (if ($k instance of xs:integer) then "integer" else "double") }, (), "range-index")
};

declare
    %test:assertEquals("5.5:double", "100:integer", "INF:double")
function tyv:lists-integer-keys-from-a-start-value() {
    util:index-keys(collection("/db/tyv-range")//tyvlong, "5.2", function($k, $n) { string($k) || ":" || (if ($k instance of xs:integer) then "integer" else "double") }, (), "range-index")
};

declare
    %test:assertEquals("4")
function tyv:lists-double-keys-from-minus-infinity() {
    count(util:index-keys(collection("/db/tyv-range")//tyvdouble, "-INF", function($k, $n) { $k }, (), "range-index"))
};

declare
    %test:assertEquals("20200101000000000")
function tyv:lists-datetime-keys-by-their-year() {
    util:index-keys(collection("/db/tyv-range")//tyvdatetime, "2020", function($k, $n) { $k }, (), "range-index")
};

declare
    %test:assertEquals("-1", "5", "100", "200")
function tyv:lists-keys-of-a-derived-integer-field() {
    collection("/db/tyv-field")/range:index-keys-for-field("tyvfbyte", function($k, $n) { $k }, 100)
};

declare
    %test:assertEquals("1", "5", "5.5", "100", "Infinity")
function tyv:lists-keys-of-an-integer-field() {
    collection("/db/tyv-field")/range:index-keys-for-field("tyvflong", function($k, $n) { $k }, 100)
};

declare
    %test:assertEquals("100", "200")
function tyv:lists-keys-of-a-field-from-a-start-value() {
    collection("/db/tyv-field")/range:index-keys-for-field("tyvfbyte", "50", function($k, $n) { $k }, 100)
};

declare
    %test:assertEquals("-1", "5")
function tyv:lists-keys-of-a-field-up-to-the-maximum() {
    collection("/db/tyv-field")/range:index-keys-for-field("tyvfbyte", function($k, $n) { $k }, 2)
};

declare
    %test:assertEquals("-1", "5", "100", "200")
function tyv:lists-keys-of-a-field-without-a-maximum() {
    collection("/db/tyv-field")/range:index-keys-for-field("tyvfbyte", function($k, $n) { $k }, ())
};

(: range functions, which cast their key to the type of the index :)

declare
    %test:assertEquals("3")
function tyv:explicit-equal-keeps-the-fraction-of-the-key() {
    string-join(collection("/db/tyv-range")//tyve[range:eq(tyvlong, 5.5)]/@tyvid, " ")
};

declare
    %test:assertEquals("4 6")
function tyv:explicit-above-keeps-the-fraction-of-the-key() {
    string-join(collection("/db/tyv-range")//tyve[range:gt(tyvlong, 5.5)]/@tyvid, " ")
};

declare
    %test:assertEquals("3")
function tyv:explicit-field-equal-keeps-the-fraction-of-the-key() {
    string-join(collection("/db/tyv-field")//tyve[range:field-eq("tyvflong", 5.5)]/@tyvid, " ")
};

declare
    %test:assertEquals("1")
function tyv:explicit-equal-takes-infinity-on-a-decimal-index() {
    string-join(collection("/db/tyv-range")//tyve[range:eq(tyvdecimal, xs:double('INF'))]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2")
function tyv:explicit-equal-casts-a-string-key() {
    string-join(collection("/db/tyv-range")//tyve[range:eq(tyvlong, "5")]/@tyvid, " ")
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:decimal-key-on-an-integer-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvlong = 5.5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:decimal-key-on-an-integer-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvlong = 5.5])
};

declare
    %test:assertEquals("1 2")
function tyv:range-integer-minus-zero-equals-zero() {
    string-join(collection("/db/tyv-range")//tyve[tyvzerointeger = 0]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2 3")
function tyv:range-integer-minus-zero-is-not-below-zero() {
    string-join(collection("/db/tyv-range")//tyve[tyvzerointeger >= 0]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2")
function tyv:range-double-minus-zero-equals-zero() {
    string-join(collection("/db/tyv-range")//tyve[tyvzerodouble = 0]/@tyvid, " ")
};

declare
    %test:assertEquals("")
function tyv:range-double-nothing-is-below-zero() {
    string-join(collection("/db/tyv-range")//tyve[tyvzerodouble < 0]/@tyvid, " ")
};

declare
    %test:assertEquals("2")
function tyv:range-case-insensitive-boolean-does-not-read-upper-case() {
    string-join(collection("/db/tyv-range")//tyve[tyvcaseboolean = true()]/@tyvid, " ")
};

declare
    %test:assertEquals("1")
function tyv:range-converted-integer-is-found() {
    string-join(collection("/db/tyv-range")//tyve[tyvconvertedinteger = 5]/@tyvid, " ")
};

declare
    %test:assertEquals("1")
function tyv:range-converted-float-is-found() {
    string-join(collection("/db/tyv-range")//tyve[tyvconvertedfloat = xs:float("1.5")]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2")
function tyv:field-integer-minus-zero-equals-zero() {
    string-join(collection("/db/tyv-field")//tyve[tyvzerointeger = 0]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2 3")
function tyv:field-integer-minus-zero-is-not-below-zero() {
    string-join(collection("/db/tyv-field")//tyve[tyvzerointeger >= 0]/@tyvid, " ")
};

declare
    %test:assertEquals("1 2")
function tyv:field-double-minus-zero-equals-zero() {
    string-join(collection("/db/tyv-field")//tyve[tyvzerodouble = 0]/@tyvid, " ")
};

declare
    %test:assertEquals("")
function tyv:field-double-nothing-is-below-zero() {
    string-join(collection("/db/tyv-field")//tyve[tyvzerodouble < 0]/@tyvid, " ")
};

declare
    %test:assertEquals("2")
function tyv:field-case-insensitive-boolean-does-not-read-upper-case() {
    string-join(collection("/db/tyv-field")//tyve[tyvcaseboolean = true()]/@tyvid, " ")
};

declare
    %test:assertEquals("1")
function tyv:field-converted-integer-is-found() {
    string-join(collection("/db/tyv-field")//tyve[tyvconvertedinteger = 5]/@tyvid, " ")
};

declare
    %test:assertEquals("1")
function tyv:field-converted-float-is-found() {
    string-join(collection("/db/tyv-field")//tyve[tyvconvertedfloat = xs:float("1.5")]/@tyvid, " ")
};

(: the index answered :)

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:byte-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvbyte = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:byte-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvbyte = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:int-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvint = 3000000000])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:int-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvint = 3000000000])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:unsignedint-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvunsignedint = 3000000000])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:unsignedint-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvunsignedint = 3000000000])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:integer-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvinteger = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:integer-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvinteger = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:boolean-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvboolean = true()])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:boolean-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvboolean = true()])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:double-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvdouble > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:double-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvdouble > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:float-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvfloat > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:float-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvfloat > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:decimal-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvdecimal > 1])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:decimal-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvdecimal > 1])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:datetime-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvdatetime > xs:dateTime('2020-01-01T00:00:00')])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:datetime-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvdatetime > xs:dateTime('2020-01-01T00:00:00')])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:token-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvtoken = 'abc'])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:token-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvtoken = 'abc'])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:long-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvlong = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:long-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvlong = 5])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:floatprecision-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvfloatprecision = 0.1])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:floatprecision-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvfloatprecision = 0.1])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:casedouble-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvcasedouble > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:casedouble-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvcasedouble > 0])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:casedatetime-range-uses-the-index() {
    count(collection("/db/tyv-range")//tyve[tyvcasedatetime > xs:dateTime('2000-01-01T00:00:00Z')])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function tyv:casedatetime-field-uses-the-index() {
    count(collection("/db/tyv-field")//tyve[tyvcasedatetime > xs:dateTime('2000-01-01T00:00:00Z')])
};
