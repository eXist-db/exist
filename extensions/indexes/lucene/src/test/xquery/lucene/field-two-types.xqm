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
 : One full-text field name with one type in a collection and another in a second (#7124): the second collection's nodes stay searchable and their fields readable.
 :)
module namespace ftk="http://exist-db.org/xquery/lucene/field-two-types/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:setUp
function ftk:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "ftk-a"),
    xmldb:store("/db/system/config/db/ftk-a", "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0"><index xmlns:xs="http://www.w3.org/2001/XMLSchema"><lucene><text qname="ftk0"><field name="ftk-f0" expression="v"/></text><text qname="ftk1"><field name="ftk-f1" expression="v" type="xs:integer"/></text><text qname="ftk2"><field name="ftk-f2" expression="v" type="xs:integer"/></text><text qname="ftk3"><field name="ftk-f3" expression="v" type="xs:date"/></text><text qname="ftk4"><field name="ftk-f4" expression="v" binary="yes"/></text></lucene></index></collection>),
    xmldb:create-collection("/db", "ftk-a"),
    xmldb:store("/db/ftk-a", "d.xml", <r><ftk0>hello <v>x</v></ftk0><ftk1>hello <v>5</v></ftk1><ftk2>hello <v>5</v></ftk2><ftk3>hello <v>2020-01-01</v></ftk3><ftk4>hello <v>x</v></ftk4></r>),
    xmldb:create-collection("/db/system/config/db", "ftk-b"),
    xmldb:store("/db/system/config/db/ftk-b", "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0"><index xmlns:xs="http://www.w3.org/2001/XMLSchema"><lucene><text qname="ftk0"><field name="ftk-f0" expression="v" type="xs:date"/></text><text qname="ftk1"><field name="ftk-f1" expression="v"/></text><text qname="ftk2"><field name="ftk-f2" expression="v" type="xs:int"/></text><text qname="ftk3"><field name="ftk-f3" expression="v" type="xs:dateTime"/></text><text qname="ftk4"><field name="ftk-f4" expression="v"/></text></lucene></index></collection>),
    xmldb:create-collection("/db", "ftk-b"),
    xmldb:store("/db/ftk-b", "d.xml", <r><ftk0>hello <v>2020-01-01</v></ftk0><ftk1>hello <v>x</v></ftk1><ftk2>hello <v>5</v></ftk2><ftk3>hello <v>2020-01-01T00:00:00</v></ftk3><ftk4>hello <v>x</v></ftk4></r>)
};

declare
    %test:tearDown
function ftk:tearDown() {
    xmldb:remove("/db/ftk-a"), xmldb:remove("/db/system/config/db/ftk-a"),
    xmldb:remove("/db/ftk-b"), xmldb:remove("/db/system/config/db/ftk-b")
};

declare
    %test:assertEquals("1")
function ftk:string-then-date-keeps-the-node-searchable() {
    count(collection("/db/ftk-b")//ftk0[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:string-then-date-leaves-the-first-searchable() {
    count(collection("/db/ftk-a")//ftk0[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:integer-then-string-keeps-the-node-searchable() {
    count(collection("/db/ftk-b")//ftk1[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:integer-then-string-leaves-the-first-searchable() {
    count(collection("/db/ftk-a")//ftk1[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:integer-then-int-keeps-the-node-searchable() {
    count(collection("/db/ftk-b")//ftk2[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:integer-then-int-leaves-the-first-searchable() {
    count(collection("/db/ftk-a")//ftk2[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:date-then-datetime-keeps-the-node-searchable() {
    count(collection("/db/ftk-b")//ftk3[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:date-then-datetime-leaves-the-first-searchable() {
    count(collection("/db/ftk-a")//ftk3[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:binary-then-text-keeps-the-node-searchable() {
    count(collection("/db/ftk-b")//ftk4[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:binary-then-text-leaves-the-first-searchable() {
    count(collection("/db/ftk-a")//ftk4[ft:query(., "hello")])
};

declare
    %test:assertEquals("1")
function ftk:the-string-field-after-an-integer-field-is-searchable-by-name() {
    count(collection("/db/ftk-b")//ftk1[ft:query(., "ftk-f1:x")])
};

declare
    %test:assertEquals("x")
function ftk:the-string-field-of-the-second-collection-is-read() {
    collection("/db/ftk-b")//ftk1[ft:query(., "hello", map { "fields": "ftk-f1" })] ! string(ft:field(., "ftk-f1"))
};

declare
    %test:assertEquals("5")
function ftk:the-integer-field-of-the-second-collection-is-read() {
    collection("/db/ftk-b")//ftk2[ft:query(., "hello", map { "fields": "ftk-f2" })] ! string(ft:field(., "ftk-f2"))
};
