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
 : Regression tests for wildcard terms inside XML Lucene phrase queries.
 :)
module namespace pwt="http://exist-db.org/xquery/lucene/phrase-wildcard-terms/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $pwt:COLLECTION_NAME := "lucene-phrase-wildcard-terms";
declare variable $pwt:COLLECTION := "/db/" || $pwt:COLLECTION_NAME;
declare variable $pwt:CONFIG_COLLECTION := "/db/system/config/db/" || $pwt:COLLECTION_NAME;

declare variable $pwt:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index>
            <lucene>
                <analyzer id="keyword" class="org.apache.lucene.analysis.core.KeywordAnalyzer"/>
                <analyzer id="standard" class="org.apache.lucene.analysis.standard.StandardAnalyzer"/>
                <text qname="k" analyzer="keyword"/>
                <text qname="title" analyzer="standard"/>
            </lucene>
        </index>
    </collection>;

declare variable $pwt:DOCUMENT :=
    <root>
        <k id="amp">a&amp;b1</k>
        <k id="tilde">a~b1</k>
        <k id="hash">a#b1</k>
        <k id="less-than">a&lt;b1</k>
        <k id="quote">a"b1</k>
        <title id="hamlet">Hamlet</title>
    </root>;

declare
    %test:setUp
function pwt:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db", $pwt:COLLECTION_NAME),
    xmldb:create-collection("/db/system/config/db", $pwt:COLLECTION_NAME),
    xmldb:store($pwt:CONFIG_COLLECTION, "collection.xconf", $pwt:CONFIG),
    xmldb:store($pwt:COLLECTION, "terms.xml", $pwt:DOCUMENT)
};

declare
    %test:tearDown
function pwt:teardown() {
    xmldb:remove($pwt:COLLECTION),
    xmldb:remove($pwt:CONFIG_COLLECTION)
};

declare
    %test:assertEquals("amp")
function pwt:phrase-wildcard-matches-ampersand() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a&amp;b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("hash")
function pwt:phrase-wildcard-matches-hash() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a#b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("less-than")
function pwt:phrase-wildcard-matches-less-than() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a&lt;b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("quote")
function pwt:phrase-wildcard-matches-quote() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a"b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("tilde")
function pwt:phrase-wildcard-matches-tilde() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a~b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("amp", "tilde", "hash", "less-than", "quote")
function pwt:phrase-wildcard-matches-internal-asterisk() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a*b1</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("hamlet")
function pwt:phrase-wildcard-normalizes-with-field-analyzer() {
    collection($pwt:COLLECTION)//title[ft:query(., <query><phrase><term>Ham*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("amp", "tilde", "hash", "less-than", "quote")
function pwt:phrase-wildcard-matches-question-mark() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a?b*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEquals("amp", "tilde", "hash", "less-than", "quote")
function pwt:phrase-wildcard-matches-all-terms() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertEmpty
function pwt:phrase-wildcard-escaped-star-is-literal() {
    collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>a\*</term></phrase></query>)]/@id/string()
};

declare
    %test:assertTrue
function pwt:phrase-and-wildcard-forms-agree() {
    let $patterns := ("a" || codepoints-to-string(38) || "b*", "a~b*", "a#b*", "a<b*", 'a"b*', "a*b1", "a?b*", "*", "a\*")
    return
        (every $pattern in $patterns satisfies deep-equal(
            collection($pwt:COLLECTION)//k[ft:query(., <query><phrase><term>{$pattern}</term></phrase></query>)]/@id/string(),
            collection($pwt:COLLECTION)//k[ft:query(., <query><wildcard>{$pattern}</wildcard></query>)]/@id/string()
        ))
        and deep-equal(
            collection($pwt:COLLECTION)//title[ft:query(., <query><phrase><term>Ham*</term></phrase></query>)]/@id/string(),
            collection($pwt:COLLECTION)//title[ft:query(., <query><wildcard>Ham*</wildcard></query>)]/@id/string()
        )
};
