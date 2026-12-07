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
 : One element or field name with one type in a collection and another type in a second (#7124): each collection's range index holds its own values.
 :)
module namespace rtk="http://exist-db.org/xquery/range/name-two-types/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:setUp
function rtk:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "rtk-a"),
    xmldb:store("/db/system/config/db/rtk-a", "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0"><index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range><create qname="rtka" type="xs:date"/><create qname="rtkb" type="xs:string"/><create qname="rtke"><field name="rtk-name" match="v"/></create></range></index></collection>),
    xmldb:create-collection("/db", "rtk-a"),
    xmldb:store("/db/rtk-a", "d.xml", <r><rtka>2020-01-01</rtka><rtkb>5</rtkb><rtke><v>2020-01-01</v></rtke></r>),
    xmldb:create-collection("/db/system/config/db", "rtk-b"),
    xmldb:store("/db/system/config/db/rtk-b", "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0"><index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range><create qname="rtka" type="xs:string"/><create qname="rtkb" type="xs:integer"/><create qname="rtkf"><field name="rtk-name" match="v" type="xs:date"/></create></range></index></collection>),
    xmldb:create-collection("/db", "rtk-b"),
    xmldb:store("/db/rtk-b", "d.xml", <r><rtka>2020-01-01</rtka><rtkb>5</rtkb><rtkf><v>2020-01-01</v></rtkf></r>)
};

declare
    %test:tearDown
function rtk:tearDown() {
    xmldb:remove("/db/rtk-a"), xmldb:remove("/db/system/config/db/rtk-a"),
    xmldb:remove("/db/rtk-b"), xmldb:remove("/db/system/config/db/rtk-b")
};

declare
    %test:assertEquals("1")
function rtk:the-first-collection-finds-its-date() {
    count(collection("/db/rtk-a")//rtka[range:eq(., xs:date("2020-01-01"))])
};

declare
    %test:assertEquals("1")
function rtk:a-string-index-after-a-date-index-finds-its-value() {
    count(collection("/db/rtk-b")//rtka[range:eq(., "2020-01-01")])
};

declare
    %test:assertEquals("1")
function rtk:an-integer-index-after-a-string-index-finds-its-value() {
    count(collection("/db/rtk-b")//rtkb[range:eq(., 5)])
};

declare
    %test:assertEquals("1")
function rtk:a-date-field-after-a-string-field-finds-its-value() {
    count(collection("/db/rtk-b")//range:field-eq("rtk-name", xs:date("2020-01-01")))
};

declare
    %test:assertEquals("2020-01-01")
function rtk:the-keys-of-the-second-index-are-listed() {
    util:index-keys(collection("/db/rtk-b")//rtka, (), function($k, $n) { $k }, (), "range-index")
};

declare
    %test:assertEquals("2")
function rtk:a-string-comparison-over-both-finds-both() {
    count((collection("/db/rtk-a"), collection("/db/rtk-b"))//rtka[. = "2020-01-01"])
};

declare
    %test:assertEquals("2")
function rtk:a-date-comparison-over-both-finds-both() {
    count((collection("/db/rtk-a"), collection("/db/rtk-b"))//rtka[. = xs:date("2020-01-01")])
};
