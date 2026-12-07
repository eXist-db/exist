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
 : system:get-index-problems reports what a range index configuration loses or does twice (#6992): a field name defined
 : twice, fields and indexes that repeat one another, and a definition that cannot be read.
 :)
module namespace rip="http://exist-db.org/xquery/range/index-problems/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $rip:COLLECTION := "/db/rip";

declare variable $rip:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="ripdup">
                    <field name="rip-twice" match="one"/>
                    <field name="rip-twice" match="two"/>
                </create>
                <create qname="ripred">
                    <field name="rip-red-a" match="v"/>
                    <field name="rip-red-b" match="v"/>
                </create>
                <create qname="ripsame" type="xs:string"/>
                <create qname="ripsame" type="xs:string"/>
                <create qname="ripbad">
                    <field name="rip:colon" match="v"/>
                </create>
            </range>
        </index>
    </collection>;

declare variable $rip:CLEAN :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="ripcase">
                    <field name="rip-cs" match="v"/>
                    <field name="rip-ci" match="v" case="no"/>
                    <field name="rip-num" match="v" type="xs:integer"/>
                </create>
            </range>
        </index>
    </collection>;

declare
    %test:setUp
function rip:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "rip"),
    xmldb:store("/db/system/config/db/rip", "collection.xconf", $rip:CONFIG),
    xmldb:create-collection("/db", "rip"),
    xmldb:create-collection("/db/rip", "below"),
    xmldb:store($rip:COLLECTION, "docs.xml",
        <rip><ripdup><one>first</one><two>second</two></ripdup><ripsame>once</ripsame></rip>)
};

declare
    %test:tearDown
function rip:tearDown() {
    xmldb:remove($rip:COLLECTION),
    xmldb:remove("/db/system/config/db/rip")
};

declare function rip:summary($problems as element(problems)) as xs:string* {
    for $p in $problems/problem
    order by $p/@severity, $p/definition
    return $p/@severity || " " || $p/@index || " " || $p/definition
};

declare
    %test:assertEquals(
        'error range create qname="ripbad"',
        'error range field "rip-twice" match="two"',
        'warning range create qname="ripsame"',
        'warning range field "rip-red-b" match="v"')
function rip:reports-each-problem-of-a-collection() {
    rip:summary(system:get-index-problems($rip:COLLECTION))
};

declare
    %test:assertEquals('field "rip-twice" match="one"')
function rip:names-the-definition-that-applies() {
    system:get-index-problems($rip:COLLECTION)/problem[definition = 'field "rip-twice" match="two"']/conflicts-with/string()
};

declare
    %test:assertEquals(4)
function rip:a-collection-below-has-the-configuration-it-inherits() {
    count(system:get-index-problems($rip:COLLECTION || "/below")/problem)
};

declare
    %test:assertEquals(4)
function rip:checks-a-configuration-that-is-not-stored() {
    count(system:get-index-problems($rip:CONFIG)/problem)
};

declare
    %test:assertEquals(0)
function rip:fields-that-compare-differently-are-no-problem() {
    count(system:get-index-problems($rip:CLEAN)/problem)
};

declare
    %test:assertEquals("first")
function rip:the-first-definition-of-a-name-applies() {
    collection($rip:COLLECTION)/range:index-keys-for-field("rip-twice", function($key, $count) { $key }, 10)
};

declare
    %test:assertEquals("once 1")
function rip:an-index-defined-twice-holds-a-value-once() {
    util:index-keys(collection($rip:COLLECTION)//ripsame, (), function($key, $n) { $key || " " || $n[1] }, (), "range-index")
};

declare
    %test:assertEquals(4)
function rip:a-reader-of-the-collection-may-ask() {
    system:as-user("guest", "guest", count(system:get-index-problems($rip:COLLECTION)/problem))
};

(: reading a configuration creates instances of the classes it names, so only a DBA may hand one over :)
declare
    %test:assertEquals("refused")
function rip:only-a-dba-may-check-an-unstored-configuration() {
    system:as-user("guest", "guest",
        try { system:get-index-problems($rip:CLEAN), "allowed" } catch * { "refused" })
};

declare
    %test:assertEquals("error")
function rip:reports-a-converter-that-cannot-be-loaded() {
    system:get-index-problems(
        <collection xmlns="http://exist-db.org/collection-config/1.0">
            <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
                <range><create qname="ripconv" type="xs:string" converter="org.example.Typo"/></range>
            </index>
        </collection>)/problem/@severity/string()
};

declare
    %test:assertEquals("refused")
function rip:a-path-that-is-no-uri-is-an-xquery-error() {
    try { system:get-index-problems("/db/%zz"), "allowed" } catch err:FODC0002 { "refused" }
};

