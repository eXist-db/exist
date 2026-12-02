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
xquery version "3.1";

(:~
 : The XDM string value of an element or document node is the concatenation of its
 : text node descendants only, excluding processing instructions and comments.
 :)
module namespace pisv="http://exist-db.org/xquery/test/processing-instruction-string-value";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $pisv:COLLECTION := "/db/test-pi-string-value";
declare variable $pisv:INDEXED_COLLECTION := "/db/test-pi-string-value-indexed";
declare variable $pisv:UNINDEXED_COLLECTION := "/db/test-pi-string-value-unindexed";
declare variable $pisv:INDEXED_CONFIG_COLLECTION := "/db/system/config" || $pisv:INDEXED_COLLECTION;
declare variable $pisv:INDEXED_CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <create qname="e" type="xs:string"/>
        </index>
    </collection>;
declare variable $pisv:INDEXED_DOCUMENT := <doc><e>a<?pi d?>b</e><e>ab</e><e>adb</e></doc>;

declare
    %test:setUp
function pisv:setup() {
    xmldb:create-collection("/db", "test-pi-string-value"),
    xmldb:create-collection("/db/system/config/db", "test-pi-string-value-indexed"),
    xmldb:store($pisv:INDEXED_CONFIG_COLLECTION, "collection.xconf", $pisv:INDEXED_CONFIG),
    xmldb:create-collection("/db", "test-pi-string-value-indexed"),
    xmldb:create-collection("/db", "test-pi-string-value-unindexed"),
    xmldb:store($pisv:INDEXED_COLLECTION, "range-index.xml", $pisv:INDEXED_DOCUMENT),
    xmldb:store($pisv:UNINDEXED_COLLECTION, "range-index.xml", $pisv:INDEXED_DOCUMENT),
    xmldb:store($pisv:COLLECTION, "d.xml", '<?head h?><r>a<?pi d?>b<!--c-->e</r>'),
    xmldb:store($pisv:COLLECTION, "nested.xml", '<?head h?><r>a<sub>x<?inner y?><deep><?empty?>z</deep></sub>b<!--c--><?tail t?></r>'),
    xmldb:store($pisv:COLLECTION, "only-pi.xml", '<?head h?><r><?pi d?><!--c--></r>'),
    let $big := string-join((1 to 500) ! "0123456789", "")
    return xmldb:store($pisv:COLLECTION, "overflow-pi.xml", '<r>a<?big ' || $big || '?>b</r>')
};

declare
    %test:tearDown
function pisv:tearDown() {
    xmldb:remove($pisv:COLLECTION),
    xmldb:remove($pisv:INDEXED_COLLECTION),
    xmldb:remove($pisv:UNINDEXED_COLLECTION),
    xmldb:remove($pisv:INDEXED_CONFIG_COLLECTION)
};

declare %private function pisv:doc($name as xs:string) as document-node() {
    doc($pisv:COLLECTION || "/" || $name)
};

declare
    %test:assertEquals("ab", "ab", "", "ab")
function pisv:element-mem() {
    string(<r>a<?pi d?>b</r>),
    string(data(<r>a<?pi d?>b</r>)),
    string(<r><?pi d?></r>),
    string(<r>a<!--c-->b</r>)
};

declare
    %test:assertEquals("ab", "ab", "false", "true")
function pisv:element-mem-atomization-and-string-ops() {
    string(parse-xml('<r>a<?pi d?>b</r>')/r),
    string-join((<r>a<?pi d?>b</r>, <r/>), ""),
    string(contains(<r>a<?pi d?>b</r>, "d")),
    string(<r>a<?pi d?>b</r> = "ab")
};

declare
    %test:assertEquals("amnb", "ab", "acdb")
function pisv:element-nested-and-constructed-mem() {
    string(<r>a<?pi1 x?><sub>m<!--c-->n<?pi2 y?></sub>{<?pi3 z?>}b</r>),
    string(element r { "a", processing-instruction pi { "d" }, "b" }),
    string(<r>a<![CDATA[cd]]><?pi d?>b</r>)
};

declare
    %test:assertEquals("t", "ab", "h")
function pisv:document-mem() {
    string(parse-xml('<?head h?><r>t</r>')),
    string(document { processing-instruction head { "h" }, <r>a<?pi d?>b<!--c--></r>, processing-instruction tail { "t" } }),
    string(parse-xml('<?head h?><r>t</r>')/processing-instruction())
};

declare
    %test:assertEquals("ab")
function pisv:document-fragment-mem() {
    string(parse-xml-fragment('<?head h?>a<?pi d?>b<!--c-->'))
};

declare
    %test:assertEquals("abe", "abe", "abe", "abe", "d", "h")
function pisv:stored-doc-and-element() {
    let $doc := pisv:doc("d.xml")
    return (
        string($doc/r),
        string(data($doc/r)),
        string($doc),
        string(data($doc)),
        string($doc/r/processing-instruction()),
        string($doc/processing-instruction())
    )
};

declare
    %test:assertEquals("axzb", "axzb", "", "ab")
function pisv:stored-nested-and-only-pi() {
    let $nested := pisv:doc("nested.xml")
    let $onlyPi := pisv:doc("only-pi.xml")
    let $overflowPi := pisv:doc("overflow-pi.xml")
    return (
        string($nested/r),
        string($nested),
        string($onlyPi/r),
        string($overflowPi/r)
    )
};

declare
    %test:assertEquals("ab", "ab")
function pisv:document-text-and-overflow-mem() {
    let $big := string-join((1 to 500) ! "0123456789", "")
    return (
        string(document { processing-instruction head { "h" }, "a", processing-instruction pi { "d" }, "b" }),
        string(parse-xml('<r>a<?big ' || $big || '?>b</r>')/r)
    )
};

declare
    %test:assertEquals("ab", "ab", "a", "abe", "abe", "abe")
function pisv:constructed-referencing-stored-nodes() {
    let $doc := pisv:doc("d.xml")
    return (
        string(<wrap>a{$doc/r/processing-instruction()}b</wrap>),
        string(<wrap>a{$doc/r/comment()}b</wrap>),
        string(document { $doc/processing-instruction(), <r>a</r>, $doc/r/comment() }),
        string(document { $doc/r }),
        string(util:expand($doc)),
        string(util:expand($doc)/r)
    )
};


declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'range'][@optimization-level eq 'OPTIMIZED'])")
function pisv:range-index-is-used() {
    collection($pisv:INDEXED_COLLECTION)//e[. = "ab"]
};

declare
    %test:assertEquals(2, 1, 2, 1)
function pisv:indexed-and-unindexed-string-value-agree() {
    count(collection($pisv:INDEXED_COLLECTION)//e[. = "ab"]),
    count(collection($pisv:INDEXED_COLLECTION)//e[. = "adb"]),
    count(collection($pisv:UNINDEXED_COLLECTION)//e[. = "ab"]),
    count(collection($pisv:UNINDEXED_COLLECTION)//e[. = "adb"])
};
