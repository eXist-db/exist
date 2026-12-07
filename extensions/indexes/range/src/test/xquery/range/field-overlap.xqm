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
 : Range fields that match the same node, or one inside another (#6992): each field gets its value, and a comparison is
 : answered by a field that compares as the comparison does without an index. One element name per case, so one
 : configuration and one document serve all of them.
 :)
module namespace rfo="http://exist-db.org/xquery/range/field-overlap/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $rfo:COLLECTION := "/db/rfo";

declare variable $rfo:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="rfocase">
                    <field name="rfo-cs" match="title"/>
                    <field name="rfo-ci" match="title" case="no"/>
                </create>
                <create qname="rfoswap">
                    <field name="rfo-swap-ci" match="title" case="no"/>
                    <field name="rfo-swap-cs" match="title"/>
                </create>
                <create qname="rfoonlyci">
                    <field name="rfo-only-ci" match="title" case="no"/>
                </create>
                <create qname="rfoattr">
                    <field name="rfo-ka" match="@k"/>
                    <field name="rfo-kb" match="@k"/>
                </create>
                <create qname="rfonested">
                    <field name="rfo-outer" match="sec"/>
                    <field name="rfo-outer-too" match="sec"/>
                    <field name="rfo-inner" match="sec/note"/>
                </create>
                <create qname="rfoalone">
                    <field name="rfo-alone" match="sec"/>
                </create>
                <create qname="rfoapart">
                    <field name="rfo-a" match="a"/>
                    <field name="rfo-b" match="b"/>
                </create>
                <create qname="rfotyped">
                    <field name="rfo-text" match="d"/>
                    <field name="rfo-date" match="d" type="xs:date"/>
                </create>
                <create qname="rfoupd">
                    <field name="rfo-upd-outer" match="sec"/>
                    <field name="rfo-upd-inner" match="sec/note"/>
                </create>
                <create qname="rfodeep">
                    <field name="rfo-deep" match="//p" nested="no"/>
                </create>
                <create qname="rfouri">
                    <field name="rfo-uri-ci" match="url" type="xs:anyURI" case="no"/>
                    <field name="rfo-uri-cs" match="url"/>
                </create>
            </range>
        </index>
    </collection>;

declare variable $rfo:DOC :=
    <rfo>
        <rfocase id="c1"><title>Hit</title></rfocase>
        <rfocase id="c2"><title>HIT</title></rfocase>
        <rfoswap id="s1"><title>Hit</title></rfoswap>
        <rfoswap id="s2"><title>HIT</title></rfoswap>
        <rfoonlyci id="o1"><title>Hit</title></rfoonlyci>
        <rfoonlyci id="o2"><title>HIT</title></rfoonlyci>
        <rfoattr id="k1" k="v"/>
        <rfonested id="n1"><sec>before <note>mid</note> after</sec></rfonested>
        <rfoalone id="l1"><sec>before <note>mid</note> after</sec></rfoalone>
        <rfoapart id="p1"><a>x</a><b>y</b></rfoapart>
        <rfotyped id="d1"><d>2020-01-01</d></rfotyped>
        <rfotyped id="d2"><d> 2020-01-01 </d></rfotyped>
        <rfoupd id="u1"><sec>before <note>mid</note> after</sec></rfoupd>
        <rfodeep id="p1"><p>a<p>b</p></p></rfodeep>
        <rfouri id="i1"><url>HTTP://A</url></rfouri>
        <rfouri id="i2"><url>http://a</url></rfouri>
    </rfo>;

declare
    %test:setUp
function rfo:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "rfo"),
    xmldb:store("/db/system/config/db/rfo", "collection.xconf", $rfo:CONFIG),
    xmldb:create-collection("/db", "rfo"),
    xmldb:store($rfo:COLLECTION, "docs.xml", $rfo:DOC)
};

declare
    %test:tearDown
function rfo:tearDown() {
    xmldb:remove($rfo:COLLECTION),
    xmldb:remove("/db/system/config/db/rfo")
};

(: every field that matches a node gets its value :)

declare
    %test:assertEquals("HIT", "Hit", "hit")
function rfo:both-fields-of-an-element-get-the-value() {
    (collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-cs", function($key, $count) { $key }, 10), collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-ci", function($key, $count) { $key }, 10))
};

declare
    %test:assertEquals("v", "v")
function rfo:both-fields-of-an-attribute-get-the-value() {
    (collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-ka", function($key, $count) { $key }, 10), collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-kb", function($key, $count) { $key }, 10))
};

declare
    %test:assertEquals("before mid after")
function rfo:a-field-around-another-gets-all-its-text() {
    collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-outer", function($key, $count) { $key }, 10)
};

declare
    %test:assertEquals("before mid after")
function rfo:two-fields-around-another-get-all-their-text() {
    collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-outer-too", function($key, $count) { $key }, 10)
};

declare
    %test:assertEquals("mid")
function rfo:the-inner-field-gets-its-own-text() {
    collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-inner", function($key, $count) { $key }, 10)
};

declare
    %test:assertEquals("n1")
function rfo:a-lookup-finds-the-text-around-a-field() {
    string-join(collection($rfo:COLLECTION)//range:field-eq("rfo-outer", "before mid after")/@id, " ")
};

(: controls, right before the fix :)

declare
    %test:assertEquals("x", "y")
function rfo:fields-of-different-elements-get-their-own-values() {
    (collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-a", function($key, $count) { $key }, 10), collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-b", function($key, $count) { $key }, 10))
};

declare
    %test:assertEquals("before mid after")
function rfo:a-lone-field-gets-the-text-of-nested-elements() {
    collection($rfo:COLLECTION)/range:index-keys-for-field("rfo-alone", function($key, $count) { $key }, 10)
};

declare
    %test:assertEquals("o1 o2")
function rfo:a-lone-case-insensitive-field-answers-as-configured() {
    string-join(collection($rfo:COLLECTION)//rfoonlyci[title = "Hit"]/@id, " ")
};

(: a comparison is answered by a field that compares as it does without an index :)

declare
    %test:assertEquals("c1")
function rfo:equals-takes-the-case-sensitive-field-declared-first() {
    string-join(collection($rfo:COLLECTION)//rfocase[title = "Hit"]/@id, " ")
};

declare
    %test:assertEquals("s1")
function rfo:equals-takes-the-case-sensitive-field-declared-second() {
    string-join(collection($rfo:COLLECTION)//rfoswap[title = "Hit"]/@id, " ")
};

declare
    %test:assertEquals("d1 d2")
function rfo:a-date-key-takes-the-date-field() {
    string-join(collection($rfo:COLLECTION)//rfotyped[d = xs:date("2020-01-01")]/@id, " ")
};

declare
    %test:assertEquals("d1")
function rfo:a-string-key-takes-the-string-field() {
    string-join(collection($rfo:COLLECTION)//rfotyped[d = "2020-01-01"]/@id, " ")
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rfo:equals-uses-a-field() {
    count(collection($rfo:COLLECTION)//rfoswap[title = "Hit"])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rfo:a-date-key-uses-a-field() {
    count(collection($rfo:COLLECTION)//rfotyped[d = xs:date("2020-01-01")])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rfo:a-string-key-uses-a-field() {
    count(collection($rfo:COLLECTION)//rfotyped[d = "2020-01-01"])
};

(: an update indexes the changed node again, through the same collector :)

declare
    %test:assertEquals("u1", "u1")
function rfo:an-update-keeps-both-fields() {
    update insert <note>new </note> preceding collection($rfo:COLLECTION)//rfoupd/sec/note,
    collection($rfo:COLLECTION)//range:field-eq("rfo-upd-outer", "before new mid after")/@id/string(),
    collection($rfo:COLLECTION)//range:field-eq("rfo-upd-inner", "new ")/@id/string()
};

(: found by review :)

declare
    %test:assertEquals("n1")
function rfo:a-comparison-with-an-inner-element-is-not-answered-by-the-field-around-it() {
    string-join(collection($rfo:COLLECTION)//rfonested[sec/note = "mid"]/@id, " ")
};

declare
    %test:assertEquals("l1")
function rfo:a-lone-field-does-not-answer-for-an-element-inside-its-own() {
    string-join(collection($rfo:COLLECTION)//rfoalone[sec/note = "mid"]/@id, " ")
};

declare
    %test:assertEquals("p1")
function rfo:a-field-that-is-not-nested-keeps-out-the-text-of-a-match-inside-it() {
    string-join(collection($rfo:COLLECTION)//range:field-eq("rfo-deep", "a")/@id, " ")
};

declare
    %test:assertEquals("i1")
function rfo:a-case-insensitive-uri-field-comes-after-a-field-that-compares-as-written() {
    string-join(collection($rfo:COLLECTION)//rfouri[url = "HTTP://A"]/@id, " ")
};
