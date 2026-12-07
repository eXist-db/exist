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
 : One configuration that gives a field name, or an element name, two types (#7124): both are stored and found.
 :)
module namespace rtko="http://exist-db.org/xquery/range/name-two-types-one-config/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:setUp
function rtko:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "rtko-c"),
    xmldb:store("/db/system/config/db/rtko-c", "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0"><index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range><create qname="rtkc"><field name="rtk-two" match="v"/></create><create qname="rtkd"><field name="rtk-two" match="v" type="xs:integer"/></create><create qname="rtkg" type="xs:string"/><create qname="rtkg" type="xs:integer"/></range></index></collection>),
    xmldb:create-collection("/db", "rtko-c"),
    xmldb:store("/db/rtko-c", "d.xml", <r><rtkc><v>7</v></rtkc><rtkd><v>7</v></rtkd><rtkg>5</rtkg></r>)
};

declare
    %test:tearDown
function rtko:tearDown() {
    xmldb:remove("/db/rtko-c"), xmldb:remove("/db/system/config/db/rtko-c")
};

declare
    %test:assertEquals("1")
function rtko:a-field-name-with-two-types-finds-the-string() {
    count(collection("/db/rtko-c")//rtkc[v = "7"])
};

declare
    %test:assertEquals("1")
function rtko:a-field-name-with-two-types-finds-the-integer() {
    count(collection("/db/rtko-c")//rtkd[v = 7])
};

declare
    %test:assertEquals("1")
function rtko:an-element-name-with-two-types-finds-the-string() {
    count(collection("/db/rtko-c")//rtkg[. = "5"])
};

declare
    %test:assertEquals("1")
function rtko:an-element-name-with-two-types-finds-the-integer() {
    count(collection("/db/rtko-c")//rtkg[. = 5])
};
