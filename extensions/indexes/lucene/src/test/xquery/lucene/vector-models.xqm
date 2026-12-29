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
 : The sub-collections of a collection configure the vectors of one field name and dimension from different
 : models: the vectors are not comparable and the query vector carries no model, so the call is refused.
 : Two elements can do the same, in one configuration or across two; a search of one of them is still allowed.
 : The models are never loaded, the call is refused from the configurations.
 :)
module namespace t="http://exist-db.org/xquery/test/vector-models";

declare namespace test="http://exist-db.org/xquery/xqsuite";

import module namespace ft="http://exist-db.org/xquery/lucene";

declare variable $t:ROOT := "/db/test-vector-models";
declare variable $t:VEC := [1.0, 0.0, 0.0, 0.0];

declare function t:xconf($element as xs:string, $model as xs:string?) as element() {
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index>
            <lucene>
                <text qname="{$element}">
                    {
                        if (exists($model)) then
                            <vector-field name="embedding" expression="." dimension="4" embedding="local" model="{$model}"/>
                        else
                            <vector-field name="embedding" expression="embedding" dimension="4" encoding="text"/>
                    }
                </text>
            </lucene>
        </index>
    </collection>
};

declare function t:sub-collection($parent as xs:string, $name as xs:string, $model as xs:string?, $element as xs:string) {
    let $coll := xmldb:create-collection($parent, $name)
    let $conf := xmldb:create-collection("/db/system/config" || $parent, $name)
    let $_ := xmldb:store($conf, "collection.xconf", t:xconf($element, $model))
    return xmldb:store($coll, $name || ".xml", <doc>{element { $element } { <embedding>1.0 0.0 0.0 0.0</embedding> }}</doc>)
};

(: one collection configures the field name on two elements, each with its own model :)
declare function t:one-collection() {
    let $coll := xmldb:create-collection("/db", substring-after($t:ROOT, "/db/") || "-one-collection")
    let $conf := xmldb:create-collection("/db/system/config/db", substring-after($coll, "/db/"))
    let $_ := xmldb:store($conf, "collection.xconf",
        <collection xmlns="http://exist-db.org/collection-config/1.0">
            <index>
                <lucene>
                    <text qname="div">
                        <vector-field name="embedding" expression="." dimension="4" embedding="local" model="model-a"/>
                    </text>
                    <text qname="p">
                        <vector-field name="embedding" expression="." dimension="4" embedding="local" model="model-b"/>
                    </text>
                </lucene>
            </index>
        </collection>)
    return xmldb:store($coll, "doc.xml", <doc><div>text</div><p>text</p></doc>)
};

declare
    %test:setUp
function t:setup() {
    let $_ := xmldb:create-collection("/db/system/config", "db")
    let $_ := t:one-collection()
    for $layout in (
        ["two-models", ["first", "model-a", "div"], ["second", "model-b", "div"]],
        ["one-model", ["first", "model-a", "div"], ["second", "model-a", "div"]],
        ["model-and-vectors", ["first", "model-a", "div"], ["second", (), "div"]],
        ["elements-two-models", ["first", "model-a", "div"], ["second", "model-b", "p"]],
        ["elements-one-model", ["first", "model-a", "div"], ["second", "model-a", "p"]]
    )
    let $parent := xmldb:create-collection("/db", substring-after($t:ROOT, "/db/") || "-" || $layout(1))
    let $_ := xmldb:create-collection("/db/system/config/db", substring-after($parent, "/db/"))
    return (
        t:sub-collection($parent, $layout(2)(1), $layout(2)(2), $layout(2)(3)),
        t:sub-collection($parent, $layout(3)(1), $layout(3)(2), $layout(3)(3))
    )
};

declare
    %test:tearDown
function t:teardown() {
    for $layout in ("two-models", "one-model", "model-and-vectors", "one-collection",
        "elements-two-models", "elements-one-model")
    let $parent := $t:ROOT || "-" || $layout
    return (
        xmldb:remove($parent),
        xmldb:remove("/db/system/config" || $parent)
    )
};

declare
    %test:assertError("EXXQDYFT0008")
function t:two-models-by-field() {
    count(collection($t:ROOT || "-two-models")//div[ft:query-field-vector("embedding", $t:VEC, 10)])
};

declare
    %test:assertError("EXXQDYFT0008")
function t:two-models-by-step() {
    count(collection($t:ROOT || "-two-models")//div[ft:query-vector(., $t:VEC, 10)])
};

(: one collection alone has one model :)
declare
    %test:assertEquals(0)
function t:two-models-one-collection() {
    count(collection($t:ROOT || "-two-models/first")//div[ft:query-vector(., $t:VEC, 10)])
};

declare
    %test:assertEquals(0)
function t:one-model() {
    count(collection($t:ROOT || "-one-model")//div[ft:query-vector(., $t:VEC, 10)])
};

(: vectors stored as they are say nothing of a model: the one precomputed vector is found :)
declare
    %test:assertEquals(1)
function t:model-and-precomputed() {
    count(collection($t:ROOT || "-model-and-vectors")//div[ft:query-vector(., $t:VEC, 10)])
};

declare
    %test:assertEquals("EXXQDYFT0008 true")
function t:two-models-one-configuration-by-field() {
    try {
        string(count(collection($t:ROOT || "-one-collection")//div[ft:query-field-vector("embedding", $t:VEC, 10)]))
    } catch * {
        local-name-from-QName($err:code) || " " || contains($err:description, "the elements or collections of one model at a time")
    }
};

(: each element alone has one model :)
declare
    %test:assertEquals(0, 0)
function t:two-models-one-configuration-by-element() {
    count(collection($t:ROOT || "-one-collection")//div[ft:query-vector(., $t:VEC, 10)]),
    count(collection($t:ROOT || "-one-collection")//p[ft:query-vector(., $t:VEC, 10)])
};

(: the hits of both elements are ranked together, so their models count together :)
declare
    %test:assertError("EXXQDYFT0008")
function t:two-models-one-configuration-both-elements() {
    count(ft:query-vector(collection($t:ROOT || "-one-collection")//(div|p), $t:VEC, 10))
};

declare
    %test:assertError("EXXQDYFT0008")
function t:two-models-two-elements-apart() {
    count(ft:query-vector(collection($t:ROOT || "-elements-two-models")//(div|p), $t:VEC, 10))
};

declare
    %test:assertEquals(0)
function t:one-model-two-elements() {
    count(ft:query-vector(collection($t:ROOT || "-elements-one-model")//(div|p), $t:VEC, 10))
};
