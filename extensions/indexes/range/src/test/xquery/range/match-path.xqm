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
(: A range index on a path must cover the step it answers (#7226). :)
module namespace mp="http://exist-db.org/xquery/range/match-path/test";

declare namespace stats="http://exist-db.org/xquery/profiling";
declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $mp:COLLECTION := "/db/range-match-path";
declare variable $mp:CONFIG := "/db/system/config" || $mp:COLLECTION;

declare
    %test:setUp
function mp:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "range-match-path"),
    xmldb:store($mp:CONFIG, "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0">
            <index>
                <range>
                    <create match="//b"/>
                    <create match="//c/d"/>
                    <create match="/a/e"/>
                    <create match="//f/@id"/>
                    <create match="/a/g/@key"/>
                    <create match="/a/*/h"/>
                    <create match="//z/*"/>
                    <create match="/a//*/s"/>
                    <create match="/a/r//r"/>
                    <create match="//v" type="xs:string"/>
                    <create match="//v">
                        <field name="v-number" match="@n" type="xs:integer"/>
                    </create>
                    <!-- The field index can also be declared first. -->
                    <create match="//w">
                        <field name="w-number" match="@n" type="xs:integer"/>
                    </create>
                    <create qname="w" type="xs:string"/>
                </range>
            </index>
        </collection>),
    xmldb:create-collection("/db", "range-match-path"),
    xmldb:store($mp:COLLECTION, "doc.xml",
        <a>
            <b><c><b>hit</b></c></b>
            <c><d>hit</d><e>hit</e><f id="k">hit</f><g key="k"/><h>hit</h></c>
            <e>hit</e><f id="k">hit</f><g key="k"/><h>hit</h>
            <z><leaf>hit</leaf></z>
            <x><a><e>hit</e></a></x>
            <s>hit</s><p><s>hit</s><q><s>hit</s></q></p>
            <r><r>hit</r></r>
            <v n="05">foo</v><v n="5">bar</v>
            <w n="05">foo</w><w n="5">bar</w>
        </a>)
};

declare
    %test:tearDown
function mp:teardown() {
    xmldb:remove($mp:COLLECTION),
    xmldb:remove($mp:CONFIG)
};

declare %test:assertEquals(2) function mp:repeated-name() {
    count(doc($mp:COLLECTION || "/doc.xml")//b[. = "hit"])
};

declare %test:assertEquals("hit") function mp:descendant-path-stores-the-key() {
    util:index-keys(collection($mp:COLLECTION)//c/d, (), function($key, $nums) { $key }, (), "range-index")
};

declare %test:assertEquals(3) function mp:wider-element-step() {
    count(doc($mp:COLLECTION || "/doc.xml")//e[. = "hit"])
};

declare %test:assertEquals(1) function mp:variable-starts-below-the-root() {
    let $x := doc($mp:COLLECTION || "/doc.xml")//x
    return count($x/a/e[. = "hit"])
};

declare %test:assertEquals(1) function mp:wildcard-step-in-the-query() {
    count(doc($mp:COLLECTION || "/doc.xml")/a/*/e[. = "hit"])
};

declare %test:assertEquals(2) function mp:attribute-step() {
    count(doc($mp:COLLECTION || "/doc.xml")//f[@id = "k"])
};

declare %test:assertEquals(2) function mp:attribute-index-cannot-answer-for-the-element() {
    count(doc($mp:COLLECTION || "/doc.xml")//f[. = "hit"])
};

declare %test:assertEquals(2) function mp:wider-attribute-step() {
    count(doc($mp:COLLECTION || "/doc.xml")//g[@key = "k"])
};

declare %test:assertEquals(2) function mp:descendant-step-can-skip-no-nodes() {
    count(doc($mp:COLLECTION || "/doc.xml")/a//h[. = "hit"])
};

declare %test:assertEquals(1) function mp:wildcard-at-the-end-of-the-index-path() {
    count(doc($mp:COLLECTION || "/doc.xml")//z/leaf[. = "hit"])
};

declare %test:assertEquals(1, 1, 1, 1) function mp:absolute-paths-below-documents() {
    count(doc($mp:COLLECTION || "/doc.xml")/a/e[. = "hit"]),
    count(collection($mp:COLLECTION)/a/e[. = "hit"]),
    count(collection($mp:COLLECTION)/a[e = "hit"]),
    count(xmldb:xcollection($mp:COLLECTION)/a/e[. = "hit"])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mp:doc-uses-the-absolute-index() {
    doc($mp:COLLECTION || "/doc.xml")/a/e[. = "hit"]
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mp:collection-uses-the-absolute-index() {
    collection($mp:COLLECTION)/a/e[. = "hit"]
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mp:collection-uses-the-absolute-index-in-a-predicate() {
    collection($mp:COLLECTION)/a[e = "hit"]
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mp:xcollection-uses-the-absolute-index() {
    xmldb:xcollection($mp:COLLECTION)/a/e[. = "hit"]
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:function[@name eq 'doc']) and
            empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mp:variable-does-not-assume-a-document() {
    let $doc := doc($mp:COLLECTION || "/doc.xml")
    return $doc/a/e[. = "hit"]
};

(: The same cached query can start at the document one time and below it the next. :)
declare %test:assertEquals(1, 1) function mp:rebound-variable() {
    let $doc := doc($mp:COLLECTION || "/doc.xml")
    for $v in ($doc, $doc/a/x)
    return util:eval('declare variable $v external; count($v/a/e[. = "hit"])', true(), (xs:QName("v"), $v))
};

declare %test:assertEquals(3) function mp:descendant-or-self-includes-the-context() {
    count(doc($mp:COLLECTION || "/doc.xml")/a/descendant-or-self::node()/s[. = "hit"])
};

declare %test:assertEquals(2) function mp:named-descendant-or-self-includes-the-context() {
    count(doc($mp:COLLECTION || "/doc.xml")/a/r/descendant-or-self::r[. = "hit"])
};

declare %test:assertEquals(1, 2) function mp:simple-and-field-index-on-the-same-path() {
    let $doc := doc($mp:COLLECTION || "/doc.xml")
    return (count($doc//v[. = "foo"]), count($doc//v[@n = 5]))
};

declare %test:assertEquals(1, 2) function mp:qname-and-field-index-on-the-same-path() {
    let $doc := doc($mp:COLLECTION || "/doc.xml")
    return (count($doc//w[. = "foo"]), count($doc//w[@n = 5]))
};
