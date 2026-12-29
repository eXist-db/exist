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
 : system:get-index-problems reports what a Lucene index configuration does not do as written (#6992). An error is a
 : definition that writes no entries; a warning is one that still writes them, but not as written. What depends on the
 : documents is not reported: an expression that compiles and then fails on a node, and a text a typed field cannot
 : convert.
 :)
module namespace lip="http://exist-db.org/xquery/lucene/index-problems/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $lip:COLLECTION := "/db/lip";

declare variable $lip:STORED :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index>
            <lucene>
                <text match=""/>
                <text qname="lipfine"/>
            </lucene>
        </index>
    </collection>;

declare
    %test:setUp
function lip:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "lip"),
    xmldb:store("/db/system/config/db/lip", "collection.xconf", $lip:STORED),
    xmldb:create-collection("/db", "lip")
};

declare
    %test:tearDown
function lip:tearDown() {
    xmldb:remove($lip:COLLECTION),
    xmldb:remove("/db/system/config/db/lip")
};

declare function lip:check($lucene as element()*) as element(problems) {
    system:get-index-problems(
        <collection xmlns="http://exist-db.org/collection-config/1.0">
            <index xmlns:xs="http://www.w3.org/2001/XMLSchema">{ $lucene }</index>
        </collection>)
};

declare function lip:summary($problems as element(problems)) as xs:string* {
    for $p in $problems/problem
    order by $p/@severity, $p/definition
    return $p/@severity || " " || $p/@index || " " || $p/definition
};

(: a text element that cannot be read is left out, with everything in it :)
declare
    %test:assertEquals('error lucene text match=""')
function lip:a-text-without-a-path-is-reported() {
    lip:summary(lip:check(<lucene xmlns="http://exist-db.org/collection-config/1.0"><text match=""/></lucene>))
};

declare
    %test:assertEquals('error lucene text qname="lipp:x"')
function lip:a-prefix-without-a-namespace-is-reported() {
    lip:summary(lip:check(<lucene xmlns="http://exist-db.org/collection-config/1.0"><text qname="lipp:x"/></lucene>))
};

declare
    %test:assertEquals('error lucene text qname="lipb"')
function lip:a-text-is-left-out-with-its-fields() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <text qname="lipb"><field name="lipb-f"/><ignore/></text>
        </lucene>))
};

declare
    %test:assertEquals('error lucene ignore qname=""', 'error lucene inline qname=""')
function lip:an-ignore-or-inline-without-a-name-is-reported() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0"><ignore/><inline/></lucene>))
};

declare
    %test:assertEquals('error lucene module prefix="lipm"')
function lip:a-module-without-a-location-is-reported() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0"><module uri="urn:lipm" prefix="lipm"/></lucene>))
};

(: an attribute of lucene that cannot be read leaves out the whole element: name what goes with it :)
declare
    %test:assertEquals('error lucene lucene boost="x"')
function lip:a-bad-boost-leaves-out-the-lucene-element() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0" boost="x"><text qname="lipc"/></lucene>))
};

declare
    %test:assertEquals('error lucene lucene vector-store="x"')
function lip:a-bad-vector-store-leaves-out-the-lucene-element() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0" vector-store="x"><text qname="lipc"/></lucene>))
};

declare
    %test:assertTrue
function lip:the-lucene-element-names-what-it-leaves-out() {
    contains(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0" boost="x"><text qname="lipc"/><text qname="lipd"/></lucene>
    )/problem/effect, 'text qname="lipc"')
    and contains(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0" boost="x"><text qname="lipc"/><text qname="lipd"/></lucene>
    )/problem/effect, 'text qname="lipd"')
};

(: an analyzer that cannot be created is not registered, so a text that names it is left out :)
declare
    %test:assertEquals('error lucene analyzer id="lipgone"', 'error lucene analyzer id="lipstring"', 'error lucene text qname="lipuse"')
function lip:an-analyzer-that-cannot-be-created-is-reported() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <analyzer id="lipgone" class="org.example.NoSuchAnalyzer"/>
            <analyzer id="lipstring" class="java.lang.String"/>
            <text qname="lipuse" analyzer="lipgone"/>
        </lucene>))
};

(: the analyzer is created without the parameter it could not read: entries are written, with other analysis :)
declare
    %test:assertEquals('warning lucene analyzer id="lipparam"')
function lip:an-analyzer-parameter-that-cannot-be-read-is-a-warning() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <analyzer id="lipparam" class="org.apache.lucene.analysis.standard.StandardAnalyzer"><param name="n" type="int"/></analyzer>
        </lucene>))
};

declare
    %test:assertEquals('warning lucene parser class="org.example.NoSuchParser"')
function lip:a-query-parser-that-cannot-be-loaded-is-a-warning() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0"><parser class="org.example.NoSuchParser"/></lucene>))
};

(: queries use the analyzer of the index when there is none named :query :)
declare
    %test:assertEquals('warning lucene text qname="lipq"')
function lip:an-index-analyzer-without-a-query-analyzer-is-a-warning() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <analyzer id="lip:index" class="org.apache.lucene.analysis.standard.StandardAnalyzer"/>
            <text qname="lipq" field="lipqf" analyzer="lip:index"/>
        </lucene>))
};

(: an expression or condition that does not compile: that field or facet is never indexed :)
declare
    %test:assertEquals('error lucene facet dimension="lipe-d"', 'error lucene field name="lipe-c"', 'error lucene field name="lipe-f"')
function lip:an-expression-that-does-not-compile-is-reported() {
    lip:summary(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <text qname="lipe">
                <field name="lipe-f" expression="1 +"/>
                <field name="lipe-c" if="("/>
                <facet dimension="lipe-d" expression="("/>
            </text>
        </lucene>))
};

declare
    %test:assertEquals(0)
function lip:an-expression-that-compiles-is-no-problem() {
    count(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <analyzer id="lipok" class="org.apache.lucene.analysis.standard.StandardAnalyzer"/>
            <text qname="lipok" analyzer="lipok">
                <field name="lipok-f" expression="string(.)" if="true()"/>
                <facet dimension="lipok-d" expression="string(.)"/>
            </text>
            <ignore qname="lipignore"/>
        </lucene>)/problem)
};

(: what depends on the documents is not reported :)
declare
    %test:assertEquals(0)
function lip:an-expression-that-fails-on-a-node-is-not-reported() {
    count(lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <text qname="lipf"><field name="lipf-f" expression="error()"/></text>
        </lucene>)/problem)
};

(: an error writes nothing, a warning still writes entries: the effect says so :)
declare
    %test:assertEquals("4 0")
function lip:an-effect-says-whether-entries-are-written() {
    let $problems := lip:check(
        <lucene xmlns="http://exist-db.org/collection-config/1.0">
            <analyzer id="lipgone" class="org.example.NoSuchAnalyzer"/>
            <analyzer id="lip:index" class="org.apache.lucene.analysis.standard.StandardAnalyzer"/>
            <parser class="org.example.NoSuchParser"/>
            <text qname="lipq" field="lipqf" analyzer="lip:index"/>
            <text qname="lipe"><field name="lipe-f" expression="1 +"/></text>
        </lucene>)/problem
    return count($problems) || " " || count($problems[
        (@severity = 'error' and not(starts-with(effect, 'not indexed')))
        or (@severity = 'warning' and not(starts-with(effect, 'indexed, but')))])
};

declare
    %test:assertEquals('error lucene text match=""')
function lip:reports-a-stored-collection() {
    lip:summary(system:get-index-problems($lip:COLLECTION))
};

declare
    %test:assertEquals(1)
function lip:a-reader-of-the-collection-may-ask() {
    system:as-user("guest", "guest", count(system:get-index-problems($lip:COLLECTION)/problem))
};
