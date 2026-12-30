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
